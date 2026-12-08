package dev.tako.conechunkloader;

import dev.tako.conechunkloader.command.ConeCommands;
import dev.tako.conechunkloader.config.ModConfig;
import dev.tako.conechunkloader.event.PlayerEventHandler;
import dev.tako.conechunkloader.motion.PlayerMotionTracker;
import dev.tako.conechunkloader.tickets.ConeTicketManager;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Cone Chunk Loader
 *
 * プレイヤーの移動速度に応じて進行方向へ扇形にチャンクを事前ロードし、
 * 未生成エリアへの高速移動時のチャンク生成スパイクを平準化する。
 */
@Mod(ConeChunkLoader.MOD_ID)
public final class ConeChunkLoader {
    public static final String MOD_ID = "conechunkloader";
    public static final Logger LOGGER = LoggerFactory.getLogger("ConeChunkLoader");

    /** パイプラインの中核。サーバースレッド専用。 */
    public static final PlayerMotionTracker MOTION_TRACKER = new PlayerMotionTracker();
    public static final ConeTicketManager TICKET_MANAGER = new ConeTicketManager();

    public ConeChunkLoader(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(net.neoforged.fml.config.ModConfig.Type.SERVER, ModConfig.SPEC);

        NeoForge.EVENT_BUS.register(PlayerEventHandler.class);
        NeoForge.EVENT_BUS.register(ConeCommands.class);

        LOGGER.info("Cone Chunk Loader initialized");
    }
}
