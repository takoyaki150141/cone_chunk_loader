package dev.tako.conechunkloader.motion;

import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.List;

/**
 * 進行方向へ開く扇形のチャンクを列挙する。
 *
 * <p>プレイヤー中心チャンクから rangeChunks 以内のチャンクのうち、チャンク中心方向と
 * 進行方向のなす角が「開き角/2 ＋ 角パディング」以内のものを対象とする。
 * 角パディングは近距離チャンクの視半径が大きいことに由来し、{@code atan(0.7 / dist)} を加算する。
 * 結果は進行方向への射影距離が近い順（発行優先順）にソート済み。</p>
 */
public final class ConeShape {
    private ConeShape() {
    }

    /**
     * 扇形内のチャンクキー（{@link ChunkPos#asLong}）を優先順に返す。
     *
     * @param playerX playerZ 現在位置（ブロック）
     * @param dirX    dirZ  進行方向の単位ベクトル（水平面）
     * @param range   到達距離（チャンク、小数可）
     * @param apertureDegrees 扇形の開き角（度）
     */
    public static long[] enumerate(double playerX, double playerZ, double dirX, double dirZ,
                                   double range, double apertureDegrees) {
        // 非有限・非正の入力では空を返す（NaNは比較が常にfalseになり全チャンクが
        // 判定を通過してしまうため、防御として先に落とす）
        if (!Double.isFinite(playerX) || !Double.isFinite(playerZ)
                || !Double.isFinite(dirX) || !Double.isFinite(dirZ)
                || !(range > 0.0) || !Double.isFinite(apertureDegrees)) {
            return new long[0];
        }
        int centerChunkX = ((int) Math.floor(playerX)) >> 4;
        int centerChunkZ = ((int) Math.floor(playerZ)) >> 4;
        int r = (int) Math.ceil(range);
        // チャンク境界をまたぐ角の見積もり分、正方形を1チャンクぶん広く取る
        int rBound = r + 1;

        double halfAperture = Math.toRadians(apertureDegrees) / 2.0;
        double maxDistBlocks = (range + 0.5) * 16.0;

        List<Entry> found = new ArrayList<>();
        for (int cx = centerChunkX - rBound; cx <= centerChunkX + rBound; cx++) {
            for (int cz = centerChunkZ - rBound; cz <= centerChunkZ + rBound; cz++) {
                double centerX = cx * 16.0 + 8.0;
                double centerZ = cz * 16.0 + 8.0;
                double dx = centerX - playerX;
                double dz = centerZ - playerZ;
                double dist = Math.sqrt(dx * dx + dz * dz);
                if (dist > maxDistBlocks || dist < 1.0e-6) {
                    continue;
                }
                double projection = dx * dirX + dz * dirZ;
                if (projection <= 0.0) {
                    // 扇形は進行方向の半面のみ
                    continue;
                }
                double cos = projection / dist;
                // 角パディング: チャンク中心から8ブロック離れても視半径に収まる角度
                double paddedHalf = halfAperture + Math.atan(0.7 / dist);
                if (cos < Math.cos(paddedHalf)) {
                    continue;
                }
                found.add(new Entry(ChunkPos.asLong(cx, cz), projection));
            }
        }

        found.sort(null);
        long[] keys = new long[found.size()];
        for (int i = 0; i < found.size(); i++) {
            keys[i] = found.get(i).chunkKey;
        }
        return keys;
    }

    private record Entry(long chunkKey, double projection) implements Comparable<Entry> {
        @Override
        public int compareTo(Entry o) {
            return Double.compare(this.projection, o.projection);
        }
    }
}
