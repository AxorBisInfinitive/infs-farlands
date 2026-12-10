package com.inf.farlands.simulation.int1024.noise;

import love.crysh.long2.binaries.binary1280.Binary1280;

/**
 * 一个 section 的渐进会话：按角点给出密度区间，按需推进，必要时补齐精确值。
 *
 * <p>
 * 角点索引与采样器同一套：{@code (i * cornersY + j) * cornersZ + k}，其中
 * {@code cornersX = cornersZ = 16 / cellWidth + 1}、{@code cornersY = 16 / cellHeight + 1}，包含段外那一圈。
 *
 * <p>
 * 会话只在服务端主线程的填充任务里使用，状态按段持有，不跨段复用。实现方不需要考虑并发。
 */
public interface ExPrecisionSectionSession {

    /**
     * 该角点当前的密度区间。下界写入 {@code out[0]}，上界写入 {@code out[1]}。
     *
     * <p>
     * 返回 {@code false} 表示此刻给不出可用的区间：端点非有限、或下界大于上界。采样器收到假就直接走完整路径，不再
     * 追问原因。
     */
    boolean bounds(int corner, Binary1280[] out);

    /**
     * 推进一个角点。
     *
     * <p>
     * 返回 {@code true} 表示这一轮至少揭晓了一个量，或者证明了一个分支或钳制平台。返回 {@code false} 表示再推也
     * 没有东西可推，采样器据此停止循环。
     */
    boolean advance(int corner);

    /**
     * 该角点的精确密度。
     *
     * <p>
     * 必须与 {@link ExPrecisionDensity#computeExact} 逐位相同，实现方可以按角点缓存结果。
     */
    Binary1280 exact(int corner);

    /** 是否可将多个格的精确角点合成一个批次。 */
    default boolean batchesExactCorners() {
        return false;
    }

    /** 补齐选中的槽位。wanted 为 null 表示整段，已填槽位保留。 */
    default void exactCorners(boolean[] wanted, Binary1280[] out) {
        for (int slot = 0; slot < out.length; slot++) {
            if ((wanted == null || wanted[slot]) && out[slot] == null) {
                out[slot] = this.exact(slot);
            }
        }
    }

    /** 可分解路径可按批次取得非 depth 项。返回假则由调用方逐点求值。 */
    default boolean exactRemaining(Binary1280[] out) {
        return false;
    }
}
