package dev.tako.conechunkloader.debug;

import dev.tako.conechunkloader.ConeChunkLoader;
import dev.tako.conechunkloader.event.PlayerEventHandler;
import dev.tako.conechunkloader.motion.PlayerMotionTracker;
import dev.tako.conechunkloader.tickets.ConeTicketManager;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.UUID;

/**
 * 自動テスト用の仮想プレイヤー（案A: サーバー内ハーネス）。
 *
 * <p>実エンティティを作らず、UUID＋位置だけの仮想移動体を毎ティック進め、
 * 実プレイヤーと同一のパイプライン（計測→扇形→チケット発行）に通す。
 * これによりクライアントなしで M2/M3 の挙動を検証できる。</p>
 *
 * <p>開始方法は2通り:
 * コマンド {@code /conechunks autotest start <速度> <秒数> [yaw]}、
 * またはシステムプロパティ {@code -Dconechunkloader.autotest=<速度>,<秒数>[,<yaw>]}
 * （サーバー起動完了時にスポーン地点から自動開始。無人検証用）。</p>
 */
public final class AutoTestController {
    public static final AutoTestController INSTANCE = new AutoTestController();

    /** 仮想プレイヤーのUUID（実在プレイヤーと衝突しない固定値）。 */
    public static final UUID VIRTUAL_UUID = UUID.fromString("00000000-0000-0000-0000-0000c0e10001");

    private static final long REPORT_INTERVAL_TICKS = 100;
    /** 前方判定に使う射影距離（ブロック）。 */
    private static final double AHEAD_MIN_PROJECTION = 16.0;

    private static final class Session {
        final ServerLevel level;
        final double speed;
        final int durationTicks;
        final double dirX;
        final double dirZ;
        double x;
        double z;
        int elapsed;

        // 計測値
        long updates;
        long coneSum;
        long coneMax;
        long newTicketsSum;
        long newTicketsMax;
        int lastNew;
        double msptSum;
        double msptMax;
        double estSpeedSum;
        double estSpeedMax;
        double estDirX;
        double estDirZ;
        boolean everPaused;
        boolean lastPaused;
        int lastLive;
        long[] lastDesired = new long[0];

        Session(ServerLevel level, double x, double z, double dirX, double dirZ, double speed, int durationTicks) {
            this.level = level;
            this.x = x;
            this.z = z;
            this.dirX = dirX;
            this.dirZ = dirZ;
            this.speed = speed;
            this.durationTicks = durationTicks;
        }
    }

    private Session session;
    /** システムプロパティ起動のときtrue: テスト完了後にサーバーを自動終了する。 */
    private boolean autoStop;

    private AutoTestController() {
    }

    public boolean isRunning() {
        return session != null;
    }

    /** 直進フェーズが設定時間に達したか。 */
    public boolean isElapsed() {
        Session s = session;
        return s != null && s.elapsed >= s.durationTicks;
    }

    /** 仮想プレイヤーを開始する。実行中なら失敗して false。 */
    public boolean start(ServerLevel level, double x, double z, double yawDegrees, double speed, int seconds) {
        if (session != null) {
            return false;
        }
        double rad = Math.toRadians(yawDegrees);
        // Minecraftのyaw: 0=+Z(南), 90=-X(西)
        double dirX = -Math.sin(rad);
        double dirZ = Math.cos(rad);
        session = new Session(level, x, z, dirX, dirZ, speed, seconds * 20);
        ConeChunkLoader.LOGGER.info(
                "[AutoTest] start: speed={} b/s, duration={}s, yaw={}deg, dir=({}, {}), from=({}, {}) in {}",
                speed, seconds, yawDegrees, fmt(dirX, 3), fmt(dirZ, 3), fmt(x, 1), fmt(z, 1),
                level.dimension().location());
        return true;
    }

    /** システムプロパティによる自動開始（サーバー起動完了時に呼ぶ）。 */
    public void autoStartFromProperty(MinecraftServer server) {
        String prop = System.getProperty("conechunkloader.autotest");
        if (prop == null || prop.isBlank()) {
            return;
        }
        try {
            String[] parts = prop.split(",");
            double speed = Double.parseDouble(parts[0]);
            int seconds = Integer.parseInt(parts[1]);
            double yaw = parts.length > 2 ? Double.parseDouble(parts[2]) : 0.0;
            ServerLevel level = server.overworld();
            var spawn = level.getSharedSpawnPos();
            this.autoStop = true;
            start(level, spawn.getX() + 0.5, spawn.getZ() + 0.5, yaw, speed, seconds);
        } catch (Exception e) {
            ConeChunkLoader.LOGGER.error("[AutoTest] invalid -Dconechunkloader.autotest value: {}", prop, e);
        }
    }

    /** 毎ティック: 仮想プレイヤーを進め、実プレイヤーと同一の計測パイプラインに通す。 */
    public void serverTick(PlayerMotionTracker tracker) {
        Session s = session;
        if (s == null) {
            return;
        }
        s.x += s.dirX * s.speed / 20.0;
        s.z += s.dirZ * s.speed / 20.0;
        var motion = tracker.update(VIRTUAL_UUID, s.x, s.z);
        s.estSpeedSum += motion.speedBlocksPerSec();
        s.estSpeedMax = Math.max(s.estSpeedMax, motion.speedBlocksPerSec());
        s.estDirX = motion.dirX();
        s.estDirZ = motion.dirZ();

        double mspt = s.level.getServer().getAverageTickTimeNanos() / 1.0e6;
        s.msptSum += mspt;
        s.msptMax = Math.max(s.msptMax, mspt);

        s.elapsed++;
        if (s.elapsed % REPORT_INTERVAL_TICKS == 0) {
            report(s, motion);
        }
    }

    /** 更新タイミング（tickIntervalごと）: 扇形を計算しマネージャへ反映する。 */
    public void updateTickets(PlayerMotionTracker tracker, ConeTicketManager manager, int currentTick) {
        Session s = session;
        if (s == null) {
            return;
        }
        var motion = tracker.peek(VIRTUAL_UUID);
        long[] desired = PlayerEventHandler.computeDesired(motion, s.x, s.z);
        s.lastDesired = desired;
        int newIssued = manager.update(VIRTUAL_UUID, s.level, currentTick, desired);
        s.updates++;
        s.lastNew = newIssued;
        s.coneSum += desired.length;
        s.coneMax = Math.max(s.coneMax, desired.length);
        s.newTicketsSum += newIssued;
        s.newTicketsMax = Math.max(s.newTicketsMax, newIssued);
        s.everPaused |= manager.isPaused();
        s.lastPaused = manager.isPaused();
        s.lastLive = manager.liveCount(VIRTUAL_UUID);
    }

    /** テスト終了: サマリ出力→テレポート検知確認→後始末。 */
    public void finishAndCleanup(PlayerMotionTracker tracker, ConeTicketManager manager) {
        Session s = session;
        if (s == null) {
            return;
        }
        ConeChunkLoader.LOGGER.info("[AutoTest] === サマリ ===");
        ConeChunkLoader.LOGGER.info("[AutoTest] 設定: speed={}b/s duration={}ticks dir=({}, {})",
                s.speed, s.durationTicks, fmt(s.dirX, 3), fmt(s.dirZ, 3));
        ConeChunkLoader.LOGGER.info("[AutoTest] 推定: 速度 avg={}b/s max={}b/s, 方向=({}, {}) (真値 {})",
                fmt(s.estSpeedSum / Math.max(1, s.elapsed), 2), fmt(s.estSpeedMax, 2),
                fmt(s.estDirX, 3), fmt(s.estDirZ, 3), fmt(s.dirX, 3) + "," + fmt(s.dirZ, 3));
        ConeChunkLoader.LOGGER.info("[AutoTest] 扇形: 平均{}チャンク/最大{}チャンク, 新規発行計{}(最大{}/更新), 一時停止={}",
                s.updates == 0 ? 0 : s.coneSum / s.updates, s.coneMax,
                s.newTicketsSum, s.newTicketsMax, s.everPaused ? "あり" : "なし");
        ConeChunkLoader.LOGGER.info("[AutoTest] MSPT: avg={}ms max={}ms",
                fmt(msptAvg(s), 2), fmt(s.msptMax, 2));
        ConeChunkLoader.LOGGER.info("[AutoTest] 到達時FULL率(前方): {}", aheadFullCoverage(s));

        // テレポート検知の確認: 大ジャンプ1回でリセット・冷却に入るか
        double jumpX = s.x + s.dirX * 1024.0;
        double jumpZ = s.z + s.dirZ * 1024.0;
        var after = tracker.update(VIRTUAL_UUID, jumpX, jumpZ);
        ConeChunkLoader.LOGGER.info("[AutoTest] テレポート検知: cooling={} (期待: true), 推定速度={}b/s (期待: 0近傍)",
                after.cooling(), fmt(after.speedBlocksPerSec(), 2));

        // 後始末とリーク確認
        manager.removeAll(VIRTUAL_UUID);
        int remaining = manager.liveCount(VIRTUAL_UUID);
        tracker.remove(VIRTUAL_UUID);
        ConeChunkLoader.LOGGER.info("[AutoTest] 後始末: 残存チケット台帳={} (期待: 0)", remaining);
        ConeChunkLoader.LOGGER.info("[AutoTest] === サマリ終了 ===");
        session = null;
        if (autoStop) {
            autoStop = false;
            ConeChunkLoader.LOGGER.info("[AutoTest] 自動テスト完了につきサーバーを終了します");
            s.level.getServer().halt(false);
        }
    }

    private void report(Session s, PlayerMotionTracker.Motion motion) {
        ConeChunkLoader.LOGGER.info(
                "[AutoTest] t={}/{} pos=({}, {}) est={}b/s dir=({}, {}) cone={} live={} new={} paused={} msptAvg={} aheadFULL={}",
                s.elapsed, s.durationTicks, fmt(s.x, 1), fmt(s.z, 1),
                fmt(motion.speedBlocksPerSec(), 1), fmt(s.estDirX, 2), fmt(s.estDirZ, 2),
                s.lastDesired.length, s.lastLive, s.lastNew, s.lastPaused ? "yes" : "no",
                fmt(msptAvg(s), 1), aheadFullCoverage(s));
    }

    private static double msptAvg(Session s) {
        return s.elapsed == 0 ? 0.0 : s.msptSum / s.elapsed;
    }

    /** 進行方向に射影距離16ブロック以上先の扇形チャンクのうち、FULLまで生成済みの割合。 */
    private String aheadFullCoverage(Session s) {
        int ahead = 0;
        int full = 0;
        for (long key : s.lastDesired) {
            ChunkPos pos = new ChunkPos(key);
            double centerX = pos.x * 16.0 + 8.0;
            double centerZ = pos.z * 16.0 + 8.0;
            double dx = centerX - s.x;
            double dz = centerZ - s.z;
            if (dx * s.dirX + dz * s.dirZ < AHEAD_MIN_PROJECTION) {
                continue;
            }
            ahead++;
            if (s.level.getChunkSource().getChunk(pos.x, pos.z, ChunkStatus.FULL, false) != null) {
                full++;
            }
        }
        if (ahead == 0) {
            return "n/a(0)";
        }
        return full * 100 / ahead + "%(" + full + "/" + ahead + ")";
    }

    private static String fmt(double v, int digits) {
        return String.format("%." + digits + "f", v);
    }
}
