package dev.tako.conechunkloader.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import dev.tako.conechunkloader.config.ModConfig;
import dev.tako.conechunkloader.debug.AutoTestController;

import static dev.tako.conechunkloader.ConeChunkLoader.MOTION_TRACKER;
import static dev.tako.conechunkloader.ConeChunkLoader.TICKET_MANAGER;

/** /conechunks コマンド。status と自動テスト（仮想プレイヤー）の操作。 */
public final class ConeCommands {
    private ConeCommands() {
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(Commands.literal("conechunks")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("status").executes(ctx -> status(ctx.getSource())))
                .then(Commands.literal("autotest")
                        .then(Commands.literal("start")
                                .then(Commands.argument("speed", DoubleArgumentType.doubleArg(0.0, 200.0))
                                        .then(Commands.argument("seconds", IntegerArgumentType.integer(5, 3600))
                                                .executes(ctx -> start(ctx.getSource(),
                                                        DoubleArgumentType.getDouble(ctx, "speed"),
                                                        IntegerArgumentType.getInteger(ctx, "seconds"), 0.0f))
                                                .then(Commands.argument("yaw", FloatArgumentType.floatArg(-180.0f, 180.0f))
                                                        .executes(ctx -> start(ctx.getSource(),
                                                                DoubleArgumentType.getDouble(ctx, "speed"),
                                                                IntegerArgumentType.getInteger(ctx, "seconds"),
                                                                FloatArgumentType.getFloat(ctx, "yaw")))))))
                        .then(Commands.literal("stop").executes(ctx -> stop(ctx.getSource())))));
    }

    private static int status(CommandSourceStack source) {
        source.sendSuccess(() -> Component.literal(String.format(
                "[ConeChunkLoader] enabled=%s issuedTotal=%d paused=%s",
                ModConfig.ENABLED.get(), TICKET_MANAGER.totalIssued(), TICKET_MANAGER.isPaused())), false);
        for (ServerPlayer p : source.getServer().getPlayerList().getPlayers()) {
            var m = MOTION_TRACKER.peek(p.getUUID());
            source.sendSuccess(() -> Component.literal(String.format(
                    " %s: speed=%.1fb/s dir=(%.2f,%.2f) hasDir=%s cooling=%s liveTickets=%d",
                    p.getGameProfile().getName(),
                    m.speedBlocksPerSec(), m.dirX(), m.dirZ(), m.hasDir(), m.cooling(),
                    TICKET_MANAGER.liveCount(p.getUUID()))), false);
        }
        if (AutoTestController.INSTANCE.isRunning()) {
            source.sendSuccess(() -> Component.literal(" AutoTest: running"), false);
        }
        return 1;
    }

    private static int start(CommandSourceStack source, double speed, int seconds, float yaw) {
        var pos = source.getPosition();
        boolean ok = AutoTestController.INSTANCE.start(source.getLevel(), pos.x, pos.z, yaw, speed, seconds);
        if (ok) {
            source.sendSuccess(() -> Component.literal(String.format(
                    "[ConeChunkLoader] AutoTest started: %.1f b/s, %ds, yaw=%.0f",
                    speed, seconds, yaw)), false);
        } else {
            source.sendFailure(Component.literal("[ConeChunkLoader] AutoTest already running"));
        }
        return ok ? 1 : 0;
    }

    private static int stop(CommandSourceStack source) {
        if (!AutoTestController.INSTANCE.isRunning()) {
            source.sendFailure(Component.literal("[ConeChunkLoader] AutoTest is not running"));
            return 0;
        }
        AutoTestController.INSTANCE.finishAndCleanup(MOTION_TRACKER, TICKET_MANAGER);
        source.sendSuccess(() -> Component.literal("[ConeChunkLoader] AutoTest stopped (see log for summary)"), false);
        return 1;
    }
}
