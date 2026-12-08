package dev.tako.conechunkloader.event;

import dev.tako.conechunkloader.ConeChunkLoader;
import dev.tako.conechunkloader.config.ModConfig;
import dev.tako.conechunkloader.debug.AutoTestController;
import dev.tako.conechunkloader.debug.MsptMonitor;
import dev.tako.conechunkloader.motion.ConeShape;
import dev.tako.conechunkloader.motion.PlayerMotionTracker;
import dev.tako.conechunkloader.tickets.ConeTicketManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.UUID;

/**
 * メインパイプラインの配線。
 *
 * <ul>
 *   <li>毎ティック: 実プレイヤーと仮想プレイヤーの位置を計測（{@link PlayerTickEvent} / 自動テスト）</li>
 *   <li>tickIntervalごと: 扇形を列挙しチケットの差分を反映（{@link ServerTickEvent}）</li>
 *   <li>ログアウト・次元移動: 推定リセットとチケットの後始末</li>
 * </ul>
 */
public final class PlayerEventHandler {
    private PlayerEventHandler() {
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        AutoTestController.INSTANCE.autoStartFromProperty(event.getServer());
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        int tick = event.getServer().getTickCount();
        // MSPTモニターは enabled 設定に依存せず常時計測（A/B比較のベースライン用）
        MsptMonitor.INSTANCE.serverTick(event.getServer(), tick);

        if (!ModConfig.ENABLED.get()) {
            return;
        }
        var tracker = ConeChunkLoader.MOTION_TRACKER;
        var manager = ConeChunkLoader.TICKET_MANAGER;

        // 仮想プレイヤー（自動テスト）の計測。実プレイヤーと同一のトラッカーを通る。
        AutoTestController.INSTANCE.serverTick(tracker);
        if (AutoTestController.INSTANCE.isElapsed()) {
            AutoTestController.INSTANCE.finishAndCleanup(tracker, manager);
        }

        if (tick % ModConfig.TICK_INTERVAL.get() != 0) {
            return;
        }
        for (ServerPlayer p : event.getServer().getPlayerList().getPlayers()) {
            if (p.isSpectator()) {
                continue;
            }
            updatePlayer(p.getUUID(), p.serverLevel(), p.getX(), p.getZ(), tick);
        }
        AutoTestController.INSTANCE.updateTickets(tracker, manager, tick);
    }

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!ModConfig.ENABLED.get()) {
            return;
        }
        Player p = event.getEntity();
        if (p.level().isClientSide() || p.isSpectator()) {
            return;
        }
        ConeChunkLoader.MOTION_TRACKER.update(p.getUUID(), p.getX(), p.getZ());
    }

    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        // このイベントはクライアント側（シングルプレイのLocalPlayer）でも発火する。
        // クライアントスレッドからサーバー状態（台帳・DistanceManager）を触ると
        // レースで壊れ、SERVER config未ロードのConfigValue.get()は例外を出す。
        if (event.getEntity().level().isClientSide()) {
            return;
        }
        UUID id = event.getEntity().getUUID();
        ConeChunkLoader.MOTION_TRACKER.remove(id);
        ConeChunkLoader.TICKET_MANAGER.removeAll(id);
    }

    @SubscribeEvent
    public static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity().level().isClientSide()) {
            return;
        }
        // 旧ディメンションのチケットは期限で自然消滅に任せ、推定だけ張り直す
        ConeChunkLoader.MOTION_TRACKER.remove(event.getEntity().getUUID());
    }

    /**
     * 速度・方向の推定値から発行すべきチャンク集合（優先順）を得る。
     * 展開条件（方向あり・非冷却・最低速度以上）を満たさなければ空配列を返し、
     * 既存チケットは自然期限で畳む。
     */
    public static long[] computeDesired(PlayerMotionTracker.Motion m, double x, double z) {
        if (!m.hasDir() || m.cooling() || m.speedBlocksPerSec() < ModConfig.MIN_SPEED.get()) {
            return new long[0];
        }
        double base = ModConfig.BASE_RANGE.get();
        double range = Math.clamp(base + ModConfig.SPEED_SCALE.get() * m.speedBlocksPerSec(),
                base, ModConfig.MAX_RANGE.get());
        return ConeShape.enumerate(x, z, m.dirX(), m.dirZ(), range, ModConfig.APERTURE_DEGREES.get());
    }

    private static void updatePlayer(UUID id, ServerLevel level, double x, double z, int tick) {
        var motion = ConeChunkLoader.MOTION_TRACKER.peek(id);
        long[] desired = computeDesired(motion, x, z);
        ConeChunkLoader.TICKET_MANAGER.update(id, level, tick, desired);
    }
}
