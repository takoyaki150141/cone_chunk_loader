# Cone Chunk Loader 設計書（NeoForge 1.21.1）

## 1. 目的

プレイヤーの移動速度に応じて、進行方向に**扇形（円錐）**のチャンクを事前ロードする。
未生成エリアへの高速移動時に発生する「チャンク生成＋組み込み」のバーストを平準化し、
移動が生成処理に追いつかなくなる現象を緩和する。

## 2. 効果の範囲（重要な制限）

- チケットで追加ロードしたチャンクは**クライアントに送信されない**（送信範囲は view-distance が支配）。
  効果は「プレイヤー到着時に生成済み → スパイクなし・即表示」。
- 効かないケース:
  - 生成能力の平均が需要を下回る超高速移動（壁が遠くなるだけ）
  - 方向転換直後の新方向（基本視野でカバーし、扇形の回転補間で追従）
- view-distance を広げる代替手段より、チャンク数が少なくて済む（扇形は面積 θ·r² で正方形 (2R+1)² より省メモリ）。

## 3. 動作パイプライン（ServerTickEvent.Post、既定10ティックごと）

1. **計測**: PlayerTickEvent.Post で位置差分 → 速度（EMA平滑）、進行方向（水平面のみ、EMA回転）。
   テレポート検知（1ティックの移動量が閾値超）でトラッカーをリセットし、冷却期間は基本視野のみ。
2. **形状決定**: 速度 b/s から到達距離 r を算出。
   `r = clamp(baseRange + speedScale × speed, baseRange, maxRange)`（チャンク単位、線形・上限つき）。
   開き角は速度に依存させず固定（既定25°）。
3. **列挙**: プレイヤー中心チャンクから r 以内のチャンクのうち、
   チャンク中心方向と進行方向のなす角 ≤ 開き角 + 角パディング（近距離チャンクは視半径が大きいため atan(0.7/dist) を加算）。
4. **優先順位**: 進行方向への射影距離が近い順。1ティックあたりの新規発行数を制限（既定8）し、
   方向転換時のバーストを防ぐ。
5. **差分反映**: 新規 → チケット発行。扇形の外に出た分は期限切れに任せる（自動期限）。
6. **負荷軽減（ロードシェディング）**: 平均ティック時間が閾値（既定40ms）超えたら新規発行を一時停止。
   既存チケットは自然期限で縮む。

## 4. チケット設計

- `TicketType<UUID>` を初回使用時に作成（キー=プレイヤーUUID、期限つき・既定100ティック）。
  再追加で期限が更新されるため、毎回の再発行がそのままキープアライブになる。
- レベルは**フルチャンク相当・非ティック = 33**。
  1.21.1では `ChunkLevel.FULL_CHUNK_LEVEL` が private 定数のため、同値を再定義して使用する。
- 経路: `level.getChunkSource().chunkMap.getDistanceManager().addTicket(type, pos, 33, uuid)`。
  1.21.1の実測（decompile済みvanillaソース確認）で次はすべて public:
  `ServerChunkCache.chunkMap` / `ChunkMap.getDistanceManager()` / `DistanceManager.addTicket/removeTicket(TicketType, ChunkPos, int, T)`。
  **Access Transformer / Access Widener は不要。**
  ただし `ServerChunkCache.distanceManager` フィールド自体は private なのでフィールド直参照はしない。
- 期限の仕組み: `Ticket` は `createdTick` を持ち、`DistanceManager.purgeStaleTickets` が毎ティック
  `ticketTickCounter - createdTick > timeout` で除去する。`addTicket` は都度 `setCreatedTick` を
  上書きするため、再追加＝期限更新。
- 扇形から外れたチャンクは明示削除せず自然期限に任せる。ログアウト時のみ
  `removeTicket` で即時回収する（ディメンション移動は旧レベルのチケットが自然消滅）。
- 後始末: ログアウトで台帳破棄＋即時回収、次元移動で台帳張り直し。チケット期限が二重の安全網。

## 5. 設定（SERVER config、既定値）

| 項目 | 既定 | 意味 |
|---|---|---|
| enabled | true | 全体スイッチ |
| tickInterval | 10 | 更新間隔（ティック） |
| baseRange | 8 | 基本到達距離（チャンク） |
| maxRange | 24 | 最大到達距離 |
| speedScale | 0.5 | 速度1 b/s あたりの到達距離増分 |
| apertureDegrees | 25 | 開き角（固定） |
| minSpeed | 6 | 扇形を展開する最低速度 b/s（徒歩は対象外） |
| maxNewTicketsPerTick | 8 | 1更新あたり新規発行上限 |
| expireTicks | 100 | チケット期限（ティック） |
| maxChunksPerPlayer | 192 | 1人あたり追加ロード上限 |
| msptPauseThreshold | 40 | 新規発行を止めるMSPT閾値 |
| debugLog | false | 詳細ログ |

## 6. コマンド

- `/conechunks status` — プレイヤーごとに速度・方向・現在の範囲・アクティブチケット数・累計発行数
- `/conechunks toggle [player]` — 個人単位のON/OFF（SparkでのA/B計測用）
- `/conechunks reload` — 設定再読込

## 7. メモリ予算

追加ロード = maxChunksPerPlayer × プレイヤー数 × チャンクサイズ（数十〜数百KB）。
既定なら10人で最大約1,900チャンク ≒ 100〜400MB。上限は設定で調整可能。

## 8. プロジェクト構成

```
cone_chunk_loader/
├── build.gradle                    # NeoGradle 7 (net.neoforged.gradle.userdev) / NeoForge 21.1.x / Java 21
├── gradle.properties               # modid・バージョン・依存固定
├── settings.gradle
└── src/main/
    ├── java/dev/tako/conechunkloader/
    │   ├── ConeChunkLoader.java    # @Mod エントリ、登録・設定読込
    │   ├── config/
    │   │   └── ModConfig.java      # ModConfigSpec（上記項目）
    │   ├── motion/
    │   │   ├── PlayerMotionTracker.java  # 位置差分→速度/方向EMA、テレポート検知
    │   │   └── ConeShape.java      # 扇形のチャンク列挙・優先順位付け・角パディング
    │   ├── tickets/
    │   │   ├── ConeTicketType.java # TicketType（UUID キー、期限つき、初回使用時生成）
    │   │   └── ConeTicketManager.java    # 望ましい集合と発行済みの差分管理・発行制限・負荷軽減
    │   ├── command/
    │   │   └── ConeCommands.java   # /conechunks status|autotest start|stop
    │   ├── event/
    │   │   └── PlayerEventHandler.java   # tick・ログイン・ログアウト・次元移動
    │   └── debug/
    │       └── AutoTestController.java   # 仮想プレイヤー自動テスト（下記「12.」）
    └── resources/
        └── META-INF/neoforge.mods.toml
```

## 9. 環境

- JDK 21 / NeoForge 21.1.x（実装時点の最新に固定）/ NeoGradle 7
- modid: `conechunkloader`

## 10. マイルストーンと検証

| 段階 | 内容 | 検証方法 |
|---|---|---|
| M1 | スケルトン（ビルド・起動・設定） | ✅ 完了（ビルド成功、コミット済み） |
| M2 | 速度・方向推定 | ✅ 実装済み。仮想プレイヤーで検証 |
| M3 | 扇形チケット + status コマンド | ✅ 実装済み。仮想プレイヤーで検証 |
| M4 | 負荷軽減・仕上げ・README | Sparkで ON/OFF 比較、未生成領域への飛行でMSPT尖りの差を確認 |

検証プロトコル（M4）:
1. 事前生成なしのワールドで、未生成領域へクリエイティブ飛行（エリトラ相当の速度）
2. `/conechunks toggle` でON/OFFを切り替え、SparkのMSPTグラフを比較
3. 扇形範囲の端で地形が「先に用意されている」ことを目視確認

## 12. 仮想プレイヤー自動テスト（案A）

クライアント不要で M2/M3 の機能を検証するサーバー内ハーネス。

- 実エンティティなし。UUID＋位置のみの仮想移動体を毎ティック進め、実プレイヤーと
  同一のパイプライン（計測→扇形→チケット）に通す。
- 実クライアントのチャンク送信・描画は検証対象外（vanilla領域で、本MODは改変しない）。
- 開始方法:
  - コマンド: `/conechunks autotest start <速度b/s> <秒数> [yaw]` / `stop`
  - 無人実行: `gradlew runServer -Pconechunkloader.autotest=<速度>,<秒数>[,<yaw>]`
    （スポーンから開始、終了後にサマリ→テレポート検知確認→後始末→サーバー自動終了）
- 測定項目: 推定速度/方向の真値誤差、扇形チャンク数、新規発行数/更新、MSPT、
  前方チャンクのFULL到達率（`getChunk(cx, cz, FULL, false)`）
- テレポート検知は終了時に1024ブロックのジャンプを1回挿入して cooling に入ることを確認する。
- より本番に近い検証（実ネットワーク接続）は Mineflayer bot（案B）で補完する。
