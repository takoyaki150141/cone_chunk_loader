package dev.tako.conechunkloader.tickets;

import dev.tako.conechunkloader.config.ModConfig;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 望ましいチャンク集合（扇形）と発行済みチケットの差分管理。
 *
 * <p>発行は優先順に {@code maxNewTicketsPerTick} ずつ進め、{@code maxChunksPerPlayer} で
 * 上限を切る。扇形から外れたチャンクは明示的な削除はせず、チケット期限に任せて自然回収する
 * （vanillaが {@code purgeStaleTickets} で期限切れチケットを毎ティック除去する）。</p>
 *
 * <p>MSPTが閾値を超えた更新では新規発行も既存の期限更新も停止し、
 * 既存チケットを自然期限で縮ませる（ロードシェディング）。</p>
 */
public final class ConeTicketManager {
    /** プレイヤーごとの発行台帳。値は最終更新ティック。 */
    private static final class Session {
        final ServerLevel level;
        final Long2LongOpenHashMap issued = new Long2LongOpenHashMap();

        Session(ServerLevel level) {
            this.level = level;
        }
    }

    private final Map<UUID, Session> sessions = new HashMap<>();
    private long totalIssued;
    private boolean lastUpdatePaused;

    /**
     * 差分を反映する。
     *
     * @param desiredSorted  扇形のチャンクキー（優先順）。空配列で「扇形を畳む」
     * @param currentTick    サーバーティックカウンタ
     * @return この更新で新規発行したチケット数
     */
    public int update(UUID playerId, ServerLevel level, long currentTick, long[] desiredSorted) {
        Session s = sessions.get(playerId);
        if (s == null || s.level != level) {
            // ディメンション移動などでレベルが変わったら台帳を張り直す。
            // 旧レベルのチケットは期限で自然消滅する。
            s = new Session(level);
            sessions.put(playerId, s);
        }
        // 台帳の掃除（期限より少し余裕をもたせて残す）
        long staleBefore = currentTick - ModConfig.EXPIRE_TICKS.get() - ModConfig.TICK_INTERVAL.get();
        s.issued.long2LongEntrySet().removeIf(e -> e.getLongValue() < staleBefore);

        MinecraftServer server = level.getServer();
        this.lastUpdatePaused =
                server.getAverageTickTimeNanos() / 1.0e6 > ModConfig.MSPT_PAUSE_THRESHOLD.get();
        if (this.lastUpdatePaused) {
            // ロードシェディング: 既存チケットも更新しないので自然に縮む
            return 0;
        }

        TicketType<UUID> type = ConeTicketType.get();
        int live = s.issued.size();
        int cap = ModConfig.MAX_CHUNKS_PER_PLAYER.get();
        int newCap = ModConfig.MAX_NEW_TICKETS_PER_TICK.get();
        int newIssued = 0;
        for (long key : desiredSorted) {
            if (s.issued.containsKey(key)) {
                // 既存: 再追加で期限を更新（キープアライブ）
                addTicket(s.level, type, key, playerId);
                s.issued.put(key, currentTick);
            } else if (live < cap && newIssued < newCap) {
                addTicket(s.level, type, key, playerId);
                s.issued.put(key, currentTick);
                live++;
                newIssued++;
                totalIssued++;
            }
            // 上限に達したら以降は無視（優先順に並んでいるので近い側が残る）
        }
        return newIssued;
    }

    /** ログアウト時に明示的に全チケットを剥がす（自然期限の二重の安全網つき）。 */
    public void removeAll(UUID playerId) {
        Session s = sessions.remove(playerId);
        if (s == null) {
            return;
        }
        TicketType<UUID> type = ConeTicketType.get();
        LongSet keys = new LongOpenHashSet(s.issued.keySet());
        for (long key : keys) {
            removeTicket(s.level, type, key, playerId);
        }
    }

    public int liveCount(UUID playerId) {
        Session s = sessions.get(playerId);
        return s == null ? 0 : s.issued.size();
    }

    public long totalIssued() {
        return totalIssued;
    }

    /** 全セッションの発行済み台帳の合計（実チケット数の近似値）。 */
    public int totalLive() {
        int sum = 0;
        for (Session s : sessions.values()) {
            sum += s.issued.size();
        }
        return sum;
    }

    public boolean isPaused() {
        return lastUpdatePaused;
    }

    private static void addTicket(ServerLevel level, TicketType<UUID> type, long chunkKey, UUID playerId) {
        level.getChunkSource().chunkMap.getDistanceManager()
                .addTicket(type, new ChunkPos(chunkKey), ConeTicketType.FULL_CHUNK_TICKET_LEVEL, playerId);
    }

    private static void removeTicket(ServerLevel level, TicketType<UUID> type, long chunkKey, UUID playerId) {
        level.getChunkSource().chunkMap.getDistanceManager()
                .removeTicket(type, new ChunkPos(chunkKey), ConeTicketType.FULL_CHUNK_TICKET_LEVEL, playerId);
    }
}
