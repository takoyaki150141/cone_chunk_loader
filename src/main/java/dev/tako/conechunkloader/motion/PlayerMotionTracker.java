package dev.tako.conechunkloader.motion;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * プレイヤーごとの位置差分から速度・進行方向を推定する。
 *
 * <p>計測は毎ティック（{@code PlayerTickEvent.Post}）、扇形の更新は tickInterval ごとと
 * レートを分けている。テレポートを検知したら推定値をリセットし、しばらく扇形を畳む。</p>
 */
public final class PlayerMotionTracker {
    /** 1ティックあたりの水平移動量がこれを超えたらテレポート扱い（ブロック）。 */
    private static final double TELEPORT_THRESHOLD_PER_TICK = 16.0;
    /** テレポート検知後、扇形を畳んでおく時間（ティック）。 */
    private static final int TELEPORT_COOLDOWN_TICKS = 40;
    /** 速度EMAの平滑係数（1ティックごと）。 */
    private static final double SPEED_ALPHA = 0.2;
    /** 方向EMAの平滑係数（1ティックごと）。 */
    private static final double DIR_ALPHA = 0.3;

    /** 平滑化済みの推定値。 {@code cooling} はテレポート後の冷却期間かどうか。 */
    public record Motion(double speedBlocksPerSec, double dirX, double dirZ, boolean hasDir, boolean cooling) {
        static final Motion NONE = new Motion(0, 0, 0, false, false);
    }

    private static final class Data {
        double lastX;
        double lastZ;
        boolean hasLast;
        double emaSpeed;
        double emaDirX;
        double emaDirZ;
        boolean hasDir;
        int cooldown;
    }

    private final Map<UUID, Data> players = new HashMap<>();

    /** 毎ティックの計測。現在位置を渡し、平滑化済み推定値を返す。 */
    public Motion update(UUID id, double x, double z) {
        // 非有限な位置は無視する（1度混入するとEMAが永久に汚染される）
        if (!Double.isFinite(x) || !Double.isFinite(z)) {
            return peek(id);
        }
        Data d = players.computeIfAbsent(id, k -> new Data());
        if (d.cooldown > 0) {
            d.cooldown--;
        }
        if (d.hasLast) {
            double dx = x - d.lastX;
            double dz = z - d.lastZ;
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist > TELEPORT_THRESHOLD_PER_TICK) {
                // テレポート: 推定をリセットし冷却期間へ
                d.emaSpeed = 0.0;
                d.hasDir = false;
                d.cooldown = TELEPORT_COOLDOWN_TICKS;
            } else {
                // 1ティック = 0.05秒
                double speed = dist * 20.0;
                d.emaSpeed += (speed - d.emaSpeed) * SPEED_ALPHA;
                if (dist > 1.0e-4) {
                    double nx = dx / dist;
                    double nz = dz / dist;
                    if (d.hasDir) {
                        d.emaDirX += (nx - d.emaDirX) * DIR_ALPHA;
                        d.emaDirZ += (nz - d.emaDirZ) * DIR_ALPHA;
                        double len = Math.sqrt(d.emaDirX * d.emaDirX + d.emaDirZ * d.emaDirZ);
                        if (len > 1.0e-6) {
                            d.emaDirX /= len;
                            d.emaDirZ /= len;
                        }
                    } else {
                        d.emaDirX = nx;
                        d.emaDirZ = nz;
                        d.hasDir = true;
                    }
                }
            }
        }
        d.lastX = x;
        d.lastZ = z;
        d.hasLast = true;
        return current(d);
    }

    /** 計測を進めずに現在の推定値を取得する（status表示・更新パイプライン用）。 */
    public Motion peek(UUID id) {
        Data d = players.get(id);
        return d == null ? Motion.NONE : current(d);
    }

    private static Motion current(Data d) {
        return new Motion(d.emaSpeed, d.emaDirX, d.emaDirZ, d.hasDir, d.cooldown > 0);
    }

    /** 推定状態を破棄する（ログイン・次元移動時）。 */
    public void remove(UUID id) {
        players.remove(id);
    }
}
