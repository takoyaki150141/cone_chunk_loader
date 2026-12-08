package dev.tako.conechunkloader.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/** サーバー設定（SERVER config）。全パラメータは設計書の既定値に準拠する。 */
public final class ModConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    public static final ModConfigSpec.BooleanValue ENABLED =
            BUILDER.comment("マスタースイッチ").define("enabled", true);

    public static final ModConfigSpec.IntValue TICK_INTERVAL =
            BUILDER.comment("更新間隔（ティック）").defineInRange("tickInterval", 10, 1, 100);

    public static final ModConfigSpec.IntValue BASE_RANGE =
            BUILDER.comment("基本到達距離（チャンク）").defineInRange("baseRange", 8, 1, 32);

    public static final ModConfigSpec.IntValue MAX_RANGE =
            BUILDER.comment("最大到達距離（チャンク）").defineInRange("maxRange", 24, 1, 32);

    public static final ModConfigSpec.DoubleValue SPEED_SCALE =
            BUILDER.comment("速度1ブロック/秒あたりの到達距離増分")
                    .defineInRange("speedScale", 0.5, 0.0, 2.0);

    public static final ModConfigSpec.DoubleValue APERTURE_DEGREES =
            BUILDER.comment("扇形の開き角（度）。速度に依存させず固定する")
                    .defineInRange("apertureDegrees", 25.0, 5.0, 90.0);

    public static final ModConfigSpec.DoubleValue MIN_SPEED =
            BUILDER.comment("扇形を展開する最低速度（ブロック/秒）。徒歩は対象外")
                    .defineInRange("minSpeed", 6.0, 0.0, 50.0);

    public static final ModConfigSpec.IntValue MAX_NEW_TICKETS_PER_TICK =
            BUILDER.comment("1更新あたりの新規チケット発行上限")
                    .defineInRange("maxNewTicketsPerTick", 8, 1, 128);

    public static final ModConfigSpec.IntValue EXPIRE_TICKS =
            BUILDER.comment("チケット期限（ティック）。再追加で更新される")
                    .defineInRange("expireTicks", 100, 20, 1200);

    public static final ModConfigSpec.IntValue MAX_CHUNKS_PER_PLAYER =
            BUILDER.comment("1プレイヤーあたりの追加ロード上限")
                    .defineInRange("maxChunksPerPlayer", 192, 16, 1024);

    public static final ModConfigSpec.DoubleValue MSPT_PAUSE_THRESHOLD =
            BUILDER.comment("新規発行を一時停止するMSPT閾値")
                    .defineInRange("msptPauseThreshold", 40.0, 10.0, 200.0);

    public static final ModConfigSpec.BooleanValue DEBUG_LOG =
            BUILDER.comment("詳細ログ").define("debugLog", false);

    public static final ModConfigSpec SPEC = BUILDER.build();

    private ModConfig() {
    }
}
