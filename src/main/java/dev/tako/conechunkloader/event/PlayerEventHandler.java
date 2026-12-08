package dev.tako.conechunkloader.event;

import dev.tako.conechunkloader.ConeChunkLoader;
import dev.tako.conechunkloader.config.ModConfig;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** サーバー側イベントの受口。M1では骨格のみ。 */
public final class PlayerEventHandler {
    private PlayerEventHandler() {
    }

    /** メインパイプラインの起点。M2で速度計測、M3でチケット差分管理を接続する。 */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        // M2以降で実装
    }

    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (ModConfig.DEBUG_LOG.get()) {
            ConeChunkLoader.LOGGER.info("player logged out: {}",
                    event.getEntity().getGameProfile().getName());
        }
    }
}
