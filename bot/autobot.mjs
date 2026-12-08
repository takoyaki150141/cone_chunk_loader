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
let loggedIn = false
let attempt = 0
let retryScheduled = false

let bot
tryConnect()

// サーバー起動前の接続拒否を未捕捉例外も含めて一律リトライに集約する
process.on('uncaughtException', (err) => {
  const msg = String(err?.message ?? err)
  if (/ECONNREFUSED|ETIMEDOUT|ECONNRESET/i.test(msg)) {
    scheduleRetry(`uncaught: ${msg}`)
  } else {
    console.log(`[bot] FATAL: ${msg}`)
    process.exit(1)
  }
})

function scheduleRetry(reason) {
  if (retryScheduled || loggedIn) {
    return
  }
  if (attempt >= 60) {
    console.log('[bot] 接続リトライ上限に到達。終了します')
    process.exit(1)
  }
  retryScheduled = true
  console.log(`[bot] ${reason} - retry in 3s`)
  setTimeout(() => {
    retryScheduled = false
    tryConnect()
  }, 3000)
}

function tryConnect() {
  attempt++
  console.log(`[bot] 接続試行 ${attempt}/60 -> ${host}:${port}`)
  bot = mineflayer.createBot({
    host,
    port,
    username: 'ConeBot',
    version: '1.21.1',
    auth: 'offline',
  })
  bot.on('error', (err) => scheduleRetry(`error: ${String(err?.message ?? err)}`))
  wire()
}

function wire() {
  bot.on('login', () => {
    loggedIn = true
    console.log(`[bot] login ok: ${host}:${port}`)
  })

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
    if (!loggedIn) {
      // 接続確立前の切断（サーバー起動待ち）はリトライに委ねる
      scheduleRetry(`not logged in yet (end: ${reason})`)
      return
    }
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
  // 送信済み時刻（秒）。setIntervalはイベントループ詰まりで発火が間引かれるため、
  // 時刻ベースで補完して1パケットあたりの移動量を小さく保つ（そうしないと
  // サーバーからは1秒=33ブロックのテレポートに見え、A/Bテストが unfair になる）
  let sentUntil = 0
  const STEP_SEC = 0.05
  const MAX_CATCHUP = 40

  const timer = setInterval(() => {
    const now = Date.now()
    const elapsed = (now - flightStartMs) / 1000
    if (elapsed >= durationSec) {
      console.log('[bot] flight done -> /stop')
      clearInterval(timer)
      printSummary()
      bot.chat('/stop')
      // サーバー停止を拾えなかった場合の保険
      setTimeout(() => process.exit(0), 15000)
      return
    }
    // 遅延分を小刻みのパケットで追い越す
    let sent = 0
    while (sentUntil < elapsed && sent < MAX_CATCHUP) {
      sentUntil = Math.min(sentUntil + STEP_SEC, elapsed)
      const dist = speedBps * sentUntil
      writePosition(startX + dirX * dist, y, startZ + dirZ * dist)
      sent++
    }

    if (now - lastReport >= 5000) {
      const cps = (chunksReceived - lastReportChunks) / ((now - lastReport) / 1000)
      console.log(
        `[bot] t=${elapsed.toFixed(0)}s chunks=${chunksReceived} (+${cps.toFixed(0)}/s, ${(chunksBytes / 1e6).toFixed(1)}MB) posWrites=${posWrites}`,
      )
      lastReport = now
      lastReportChunks = chunksReceived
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
