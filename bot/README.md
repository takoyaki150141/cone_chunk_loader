# ConeBot（案B: 実ネットワーク接続テスト）

Mineflayer 製のボットがローカル開発サーバーに本物のプレイヤーとして参加し、
任意の速度で直進することで ConeChunkLoader の効果を検証する。

仮想プレイヤー（案A: `AutoTestController`）との違いは、**実プレイヤーとして
パケット・プレイヤーチケット・チャンク送信の本番経路を通る**こと。
MODのA/B比較（ON/OFFのMSPT差）はこちらで行う。

## セットアップ

```powershell
# 依存のインストール（初回のみ）
cd bot
npm install
```

サーバー側の準備（`runs/server/` 以下。通常は `abtest.ps1` が自動でやる）:

- `server.properties` に `online-mode=false`（NeoGradleの開発サーバーはデフォルトでfalse）
- `ops.json` に ConeBot を op レベル4で登録（オフラインUUIDは名前から計算）
- `config/conechunkloader-server.toml` の `enabled` を true/false

## 使い方

```powershell
# プロジェクトルートで
# A/Bテストランナー（推奨）: ワールド初期化 + 固定シード + サーバー起動 + bot直進 + 集計
powershell -NoProfile -ExecutionPolicy Bypass -File abtest.ps1 -Mode on
powershell -NoProfile -ExecutionPolicy Bypass -File abtest.ps1 -Mode off

# bot 単体（サーバーが起動済みのとき）
node bot/autobot.mjs 127.0.0.1 25565 33 60 0
#                    host port 速度b/s 秒数 yaw(度)
```

bot は飛行終了後に `/stop` を送ってサーバーを停止させるので、
一連の実行が自動で完結する（接続はサーバー起動完了まで最大60回リトライ）。

## 見るポイント

- `bot_*.log`: 受信チャンクパケット数（クライアント視点のロード進行）
- `runserver_*.log` の `[Mspt]` 行: avg / windowMax / 発行済みチケット数
  - **OFF**: プレイヤー到着時に生成が走り windowMax が尖る
  - **ON**: 先行生成済みで windowMax が下がる（効果の直接証拠）

## 仕組みメモ

- 位置送信は serverbound `position` パケット（1.21.1、`{x,y,z,onGround}`）を
  50ms ごとに直接書く。クライアント物理は止めている（`physicsEnabled=false`）。
- クリエイティブ飛行として振る舞うためサバイバル用の飛行検知・当たり判定は無関係。
- 33 m/s ≒ エリトラ巡航速度。1ティック 1.65 ブロックなので vanilla の
  「moved too quickly」閾値（100ブロック/ティック）には遠く及ばない。
