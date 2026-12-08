package dev.tako.conechunkloader.debug;

import dev.tako.conechunkloader.ConeChunkLoader;
import net.minecraft.server.MinecraftServer;

/**
 * 無人A/Bテスト用のMSPTロガー。
 *
 * <p>システムプロパティ {@code -Dconechunkloader.msptlog=true} が指定されたときだけ有効で、
 * 100ティックごとにローリング平均・直近100ティックの最大値・発行済みチケット数を
 * ログに出す。MODの {@code enabled} 設定に依存せず常時計測するため、
 * チケットOFFのベースライン測定にもそのまま使える。</p>
 */
public final class MsptMonitor {
    public static final MsptMonitor INSTANCE = new MsptMonitor();

    private static final int INTERVAL_TICKS = 100;

    private final boolean enabled;
    private double windowMaxMs;

    private MsptMonitor() {
        this.enabled = Boolean.parseBoolean(System.getProperty("conechunkloader.msptlog", "false"));
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** 毎ティック呼ぶ。有効時のみ100ティックごとにログを出す。 */
    public void serverTick(MinecraftServer server, int tick) {
        if (!enabled) {
            return;
        }
        double mspt = server.getAverageTickTimeNanos() / 1.0e6;
        this.windowMaxMs = Math.max(this.windowMaxMs, mspt);
        if (tick % INTERVAL_TICKS != 0) {
            return;
        }
        // 直近100ティックの生サンプルから窓内最大を取る
        double max = 0.0;
        for (long t : server.getTickTimesNanos()) {
            max = Math.max(max, t / 1.0e6);
        }
        ConeChunkLoader.LOGGER.info(
                "[Mspt] tick={} avg={}ms avgMax={}ms windowMax={}ms liveTickets={}",
                tick, fmt(mspt), fmt(windowMaxMs), fmt(max),
                ConeChunkLoader.TICKET_MANAGER.totalLive());
        this.windowMaxMs = 0.0;
    }

    private static String fmt(double v) {
        return String.format("%.2f", v);
    }
}
