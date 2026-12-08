/**
 * 案B: 実ネットワーク接続による ConeChunkLoader 検証 bot。
 *
 * 使い方（サーバーは offline-mode + ConeBot が op 済みであること。詳細は README.md）:
 *   node autobot.mjs [host] [port] [speedBps] [seconds] [yaw]
 *
 * - ConeBot として参加し、クリエイティブに切り替えて yaw 方向へ speed b/s で直進する。
 * - 受信チャンクパケット数を記録し、飛行終了後に /stop でサーバーを止めて終了する。
 * - サーバー起動を待つため、接続はリトライする。
 */
import mineflayer from 'mineflayer'

const host = process.argv[2] ?? '127.0.0.1'
const port = Number(process.argv[3] ?? 25565)
const speedBps = Number(process.argv[4] ?? 33)
const durationSec = Number(process.argv[5] ?? 60)
const yawDeg = Number(process.argv[6] ?? 0)

const rad = (yawDeg * Math.PI) / 180
// Minecraftのyaw: 0=+Z(南), 90=-X(西)
const dirX = -Math.sin(rad)
const dirZ = Math.cos(rad)

let chunksReceived = 0
let chunksBytes = 0
let posWrites = 0
let flightStartMs = 0

let bot
tryConnect()

function tryConnect(attempt = 1) {
  if (attempt > 60) {
    console.log('[bot] 接続リトライ上限に到達。終了します')
    process.exit(1)
  }
  console.log(`[bot] 接続試行 ${attempt}/60 -> ${host}:${port}`)
  bot = mineflayer.createBot({
    host,
    port,
    username: 'ConeBot',
    version: '1.21.1',
    auth: 'offline',
  })
  // サーバー起動前は接続が弾かれるのでリトライ
  bot.on('error', (err) => {
    const msg = String(err?.message ?? err)
    if (attempt <= 60 && /ECONNREFUSED|ETIMEDOUT|ECONNRESET/i.test(msg)) {
      setTimeout(() => tryConnect(attempt + 1), 3000)
    } else {
      console.log(`[bot] ERROR: ${msg}`)
    }
  })
  if (attempt === 1) wire()
}

function wire() {
  bot.on('login', () => console.log(`[bot] login ok: ${host}:${port}`))

  bot.on('spawn', () => {
    const p = bot.entity.position
    console.log(`[bot] spawn at (${p.x.toFixed(1)}, ${p.y.toFixed(1)}, ${p.z.toFixed(1)}) gamemode=${bot.game.gameMode}`)
    bot.chat('/gamemode creative')
    setTimeout(() => startFlight(p), 2000)
  })

  bot.on('message', (msg) => {
    const s = msg.toString()
    if (s) console.log(`[bot] << ${s}`)
  })

  bot.on('kicked', (reason) => console.log(`[bot] KICKED: ${reason}`))
  bot.on('end', (reason) => {
    console.log(`[bot] end: ${reason}`)
    printSummary()
    process.exit(0)
  })

  bot._client.on('map_chunk', (data) => {
    chunksReceived++
    chunksBytes += data?.chunkData?.length ?? 0
  })
}

function startFlight(spawnPos) {
  if (bot.game.gameMode !== 'creative') {
    console.log(`[bot] 警告: gamemode=${bot.game.gameMode}（creativeでない。サバイバル飛行はkickされる恐れ）`)
  }
  bot.physicsEnabled = false
  const y = Math.max(spawnPos.y + 8, 100) // 地形衝突を避けて高めを飛ぶ
  const startX = spawnPos.x
  const startZ = spawnPos.z
  flightStartMs = Date.now()

  console.log(`[bot] flight start: ${speedBps} b/s for ${durationSec}s dir=(${dirX.toFixed(3)}, ${dirZ.toFixed(3)})`)

  let lastReport = flightStartMs
  let lastReportChunks = 0

  const timer = setInterval(() => {
    const now = Date.now()
    const elapsed = (now - flightStartMs) / 1000
    const dist = speedBps * elapsed
    writePosition(startX + dirX * dist, y, startZ + dirZ * dist)

    if (now - lastReport >= 5000) {
      const cps = (chunksReceived - lastReportChunks) / ((now - lastReport) / 1000)
      console.log(
        `[bot] t=${elapsed.toFixed(0)}s chunks=${chunksReceived} (+${cps.toFixed(0)}/s, ${(chunksBytes / 1e6).toFixed(1)}MB) posWrites=${posWrites}`,
      )
      lastReport = now
      lastReportChunks = chunksReceived
    }
    if (elapsed >= durationSec) {
      console.log('[bot] flight done -> /stop')
      clearInterval(timer)
      printSummary()
      bot.chat('/stop')
      // サーバー停止を拾えなかった場合の保険
      setTimeout(() => process.exit(0), 15000)
    }
  }, 50)
}

function writePosition(x, y, z) {
  try {
    bot._client.write('position', { x, y, z, onGround: false })
    posWrites++
  } catch (e) {
    console.log(`[bot] position write failed: ${e.message}`)
    process.exit(1)
  }
}

function printSummary() {
  const sec = flightStartMs ? (Date.now() - flightStartMs) / 1000 : 0
  console.log('=== [bot] summary ===')
  console.log(`受信チャンクパケット: ${chunksReceived} (${(chunksBytes / 1e6).toFixed(2)} MB)`)
  console.log(`送信positionパケット: ${posWrites} (飛行${sec.toFixed(0)}秒)`)
  console.log('=====================')
}
