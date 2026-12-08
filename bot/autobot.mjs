/**
 * 案B: 実ネットワーク接続による ConeChunkLoader 検証 bot。
 *
 * 使い方（先にサーバー側の準備。詳細は README.md）:
 *   node autobot.mjs [host] [port] [speedBps] [seconds] [yaw]
 *
 * - オフラインモードのローカルサーバーに ConeBot として参加する。
 * - クリエイティブに自分で切り替え（ops.json に事前登録が必要）、
 *   yaw 方向へ speed b/s で直進する。
 * - 受信したチャンクパケット数と期間内の統計をログに出す。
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
let lastReport = Date.now()
let reportChunks = 0

const bot = mineflayer.createBot({
  host,
  port,
  username: 'ConeBot',
  version: '1.21.1',
  auth: 'offline',
})

bot.on('login', () => {
  console.log(`[bot] login ok: ${host}:${port}`)
})

bot.on('spawn', () => {
  const p = bot.entity.position
  console.log(`[bot] spawn at (${p.x.toFixed(1)}, ${p.y.toFixed(1)}, ${p.z.toFixed(1)}) gamemode=${bot.game.gameMode}`)
  bot.chat('/gamemode creative')
  setTimeout(() => startFlight(p), 1000)
})

bot.on('message', (msg) => {
  const s = msg.toString()
  if (s && !s.startsWith('<')) console.log(`[bot] << ${s}`)
})

bot.on('kicked', (reason) => console.log(`[bot] KICKED: ${reason}`))
bot.on('error', (err) => console.log(`[bot] ERROR: ${err.message}`))
bot.on('end', (reason) => {
  console.log(`[bot] end: ${reason}`)
  printSummary()
  process.exit(0)
})

function startFlight(spawnPos) {
  // クリエイティブ確認
  if (bot.game.gameMode !== 'creative') {
    console.log('[bot] creativeに切り替えられなかった。 Survivalのまま移動するとサーバーに蹴られる可能性がある')
  }
  // 物理シミュレーションを止め、位置を直接書いて進める
  bot.physicsEnabled = false
  const y = Math.max(spawnPos.y, 100) // 地形衝突を避けて高めを飛ぶ
  const startX = spawnPos.x
  const startZ = spawnPos.z
  const t0 = Date.now()

  console.log(`[bot] flight start: ${speedBps} b/s for ${durationSec}s dir=(${dirX.toFixed(3)}, ${dirZ.toFixed(3)})`)

  const timer = setInterval(() => {
    const elapsed = (Date.now() - t0) / 1000
    const dist = speedBps * elapsed
    const x = startX + dirX * dist
    const z = startZ + dirZ * dist
    writePosition(x, y, z)
    report()
    if (elapsed >= durationSec) {
      console.log('[bot] flight done')
      clearInterval(timer)
      bot.quit()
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

bot._client.on('map_chunk', (data) => {
  chunksReceived++
  chunksBytes += data?.chunkData?.length ?? 0
})

function report() {
  const now = Date.now()
  if (now - lastReport < 5000) return
  const dt = (now - lastReport) / 1000
  const cps = (chunksReceived - reportChunks) / dt
  console.log(
    `[bot] t=${((now - Date.now()) * 0 + (now - t0known(now)) / 1000).toFixed(0)}s chunks=${chunksReceived} (+${cps.toFixed(0)}/s, ${(chunksBytes / 1e6).toFixed(1)}MB) posWrites=${posWrites}`,
  )
  lastReport = now
  reportChunks = chunksReceived
}

// report用の開始時刻参照
let t0Ref = 0
function t0known(now) {
  return t0Ref || (t0Ref = now)
}

function printSummary() {
  console.log('=== [bot] サマリ ===')
  console.log(`受信チャンクパケット: ${chunksReceived} (${(chunksBytes / 1e6).toFixed(2)} MB)`)
  console.log(`送信positionパケット: ${posWrites}`)
  console.log('=====================')
}
