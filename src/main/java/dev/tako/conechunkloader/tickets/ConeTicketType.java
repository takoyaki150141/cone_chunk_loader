package dev.tako.conechunkloader.tickets;

import dev.tako.conechunkloader.config.ModConfig;
import net.minecraft.server.level.TicketType;

import java.util.Comparator;
import java.util.UUID;

/**
 * 扇形プリフェッチ用の {@link TicketType}。
 *
 * <p>キーはプレイヤーUUID。期限つきで作成し、再追加（addTicket）がそのまま期限更新
 * （vanillaの {@code Ticket#setCreatedTick} 上書き）になるため、更新パイプラインが
 * キープアライブを兼ねる。</p>
 *
 * <p>config読み込みはサーバー起動時なので、初回アクセス時に構築する。
 * 一度作った型の期限はゲーム実行中固定（期限変更は再起動で反映）。</p>
 */
public final class ConeTicketType {
    /**
     * フルチャンク相当・非ティックのチケットレベル。
     * 1.21.1の {@code ChunkLevel.FULL_CHUNK_LEVEL}（private定数）と同じ値。
     */
    public static final int FULL_CHUNK_TICKET_LEVEL = 33;

    private static TicketType<UUID> type;

    private ConeTicketType() {
    }

    public static synchronized TicketType<UUID> get() {
        if (type == null) {
            type = TicketType.create("conechunkloader:cone",
                    Comparator.comparingLong(UUID::getMostSignificantBits)
                            .thenComparingLong(UUID::getLeastSignificantBits),
                    ModConfig.EXPIRE_TICKS.get());
        }
        return type;
    }
}
