package com.inf.farlands.simulation.int1024.noise;

import com.inf.farlands.simulation.int1024.util.SectionBox;
import love.crysh.long2.binaries.binary1280.Binary1280;

/**
 * 能一次交出整段 {@code remaining} 的精确密度。
 *
 * <p>
 * 精确链的单角点入口对每个角点重跑一遍八度循环，而同一列 X 上 {@code cornersY} 乘 {@code cornersZ} 个 YZ 角点
 * 共用同一个 X 插值权重。实现方若能把那一层权重提出来，整列就只需要一次乘积，剩下的用整数加减重建。
 *
 * <p>
 * 契约有两条。返回值与 {@link ExPrecisionSeparableDensity} 的 {@code computeRemaining} 逐位相同；槽位是
 * {@code (i * cornersY + j) * cornersZ + k}，与采样器同一套。返回 {@code null} 表示这一次不接管，采样器退回逐角点
 * 求值。
 *
 * <p>
 * 只在采样器的可分解档里被问一次。不实现在本接口上的密度不受影响，也不需要任何标记。
 */
public interface ExPrecisionRemainingBatch {

    /**
     * 一段的全部 {@code remaining}。
     *
     * @param box        段的方块范围
     * @param cellWidth  水平两轴的格边长
     * @param cellHeight 竖直轴的格边长
     * @return 逐角点的 {@code remaining}，或 {@code null} 表示不接管
     */
    Binary1280[] remainingBatch(SectionBox box, int cellWidth, int cellHeight);
}
