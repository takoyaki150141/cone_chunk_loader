package dev.tako.conechunkloader;

import dev.tako.conechunkloader.command.ConeCommands;
import dev.tako.conechunkloader.config.ModConfig;
import dev.tako.conechunkloader.event.PlayerEventHandler;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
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

    public ConeChunkLoader(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.SERVER, ModConfig.class);

        NeoForge.EVENT_BUS.register(PlayerEventHandler.class);
        NeoForge.EVENT_BUS.register(ConeCommands.class);

        LOGGER.info("Cone Chunk Loader initialized");
    }
}
