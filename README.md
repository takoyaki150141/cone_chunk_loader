# Cone Chunk Loader

Minecraft 1.21.1 (NeoForge) 向けチャンク先行ロードMOD。
プレイヤーの移動速度に応じて、**進行方向へ扇形に広がる範囲**を事前にロードしておくことで、高速移動時のチャンク生成スパイクを平準化する。

## 動作の概要

- サーバーが定期的に各プレイヤーの速度と進行方向を推定する（移動履歴のリングバッファから計算）
- 速度がしきい値（既定 6 b/s）を超えると、進行方向中心・開き角 25° の扇形をロード対象にする
- 到達距離は `baseRange + speedScale × speed`（チャンク）。`baseRange=8, maxRange=24, speedScale=0.5` なので、33 b/s（エリトラ巡航相当）なら 24 チャンク先まで
- チケットは `TicketType<UUID>` で登録。期限 100 ティック、再追加で更新。プレイヤーが近づくと自然にvanillaプレイヤーチケットへ引き継がれ、遠のくと期限切れで回収される
- テレポート検知（1ティックあたり大ジャンプ）で速度推定をリセット。大域転送後に一瞬で遠方をロードしない
- MSPT が閾値（既定 40ms）を超えた間は新規チケット発行を一時停止し、サーバー負荷を優先する

チャンクは「フルチャンク相当（レベル33）」でロードする。エンティティティックは走らないため、ロードコストは最小限に抑えている。

## 設定（SERVER config: `config/conechunkloader-server.toml`）

| キー | 既定値 | 意味 |
|---|---|---|
| `enabled` | `true` | マスタースイッチ |
| `tickInterval` | `10` | 更新間隔（ティック） |
| `baseRange` | `8` | 基本到達距離（チャンク） |
| `maxRange` | `24` | 最大到達距離（チャンク） |
| `speedScale` | `0.5` | 速度1 b/sあたりの到達距離増分 |
| `apertureDegrees` | `25.0` | 扇形の開き角（度） |
| `minSpeed` | `6.0` | 扇形を展開する最低速度（b/s） |
| `maxNewTicketsPerTick` | `8` | 1更新あたりの新規チケット発行上限 |
| `expireTicks` | `100` | チケット期限（ティック） |
| `maxChunksPerPlayer` | `192` | 1プレイヤーあたりの追加ロード上限 |
| `msptPauseThreshold` | `40.0` | 新規発行を一時停止するMSPT閾値 |
| `debugLog` | `false` | 詳細ログ |

## コマンド（op権限）

- `/conechunkloader status` — 現在のセッション数・発行済みチケット数・一時停止状態を表示
- `/conechunkloader autotest start <速度> <秒数>` / `stop` — 仮想プレイヤーによる無人テスト（後述）

## ビルド

JDK 21 が必要（`JAVA_HOME` を指定）。

```bat
cmd /c "set JAVA_HOME=C:\tools\jdk21&& gradlew.bat build --console=plain"
```

成果物は `build/libs/` に出力される。

## テスト

### 案A: 仮想プレイヤー（無人・単体検証）

実プレイヤーを介さず、サーバー内部で仮想の移動者を動かしてパイプライン全体を検証する。

```bat
gradlew.bat runServer -Pconechunkloader.autotest=33,60 --console=plain
```

`-Pconechunkloader.autotest=<速度b/s>,<秒数>[,<yaw度>]`。テスト終了後に自動でサーバーを終了する。`[AutoTest]` ログに速度推定・扇形チャンク数・発行数・MSPT・前方FULL率が出る。

### 案B: Mineflayer bot（実ネットワーク・A/B比較）

本物のプレイヤーとしてローカルサーバーに参加し、直進することで実運用経路（パケット・プレイヤーチケット・チャンク送信）を通して検証する。詳細は [bot/README.md](bot/README.md)。

```powershell
# ON（MOD有効）と OFF（無効）で同一条件を再現し、MSPTを比較
powershell -NoProfile -ExecutionPolicy Bypass -File abtest.ps1 -Mode on  -Speed 33 -Seconds 60
powershell -NoProfile -ExecutionPolicy Bypass -File abtest.ps1 -Mode off -Speed 33 -Seconds 60
```

ランナーは ワールド初期化 → 固定シード(12345) → config書き換え → サーバー起動 → bot直進 → `/stop` → MSPT集計までを自動で行う。結果は `runserver_<mode>.log` / `bot_<mode>.log`。

- OFF: プレイヤー到着時にチャンク生成が走り、MSPTが尖る
- ON: 先行生成済みのためMSPTの尖りが減る（効果の直接証拠）

## プロジェクト構成

```
src/main/java/dev/tako/conechunkloader/
  ConeChunkLoader.java        エントリポイント
  motion/PlayerMotionTracker  速度・方向推定（リングバッファ）
  motion/ConeShape            扇形チャンク列挙
  tickets/ConeTicketType      TicketType定義
  tickets/ConeTicketManager   チケット台帳・発行律速・期限回収
  event/PlayerEventHandler    ServerTick配線・テレポート検知
  command/ConeCommands        /conechunkloader
  debug/AutoTestController    案A 仮想プレイヤー
  debug/MsptMonitor           MSPT常時ログ（A/B比較用）
bot/                          案B Mineflayer bot
abtest.ps1                    A/Bテストランナー
DESIGN.md                     設計書
```

## 設計の要点（詳細は DESIGN.md）

- チケット登録経路はvanillaのpublic APIのみ（`ChunkMap.getDistanceManager().addTicket(...)`）。Access Transformer不要
- 発行は毎更新 `maxNewTicketsPerTick` 件ずつに律速。一気に発行してスパイクを作らない
- 台帳管理により同一チャンクの重複発行を避け、期限切れは自然回収に任せる
