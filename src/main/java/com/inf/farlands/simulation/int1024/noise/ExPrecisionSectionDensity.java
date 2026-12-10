package com.inf.farlands.simulation.int1024.noise;

import love.crysh.long2.ints.Int1024;

/**
 * 能为一个 section 打开渐进会话的精确密度。
 *
 * <p>
 * 采样器认出本接口之后不再直接求满全部角点，而是向会话要角点区间、按需推进；证不出材料判据就退回完整求值。三条实现
 * 契约：
 *
 * <ol>
 * <li>{@link ExPrecisionSectionSession#bounds} 返回真时，区间必须包含该角点的精确值。</li>
 * <li>{@link ExPrecisionSectionSession#advance} 单调，且返回真必须至少揭晓一个新量或证明一个分支或平台。</li>
 * <li>{@link ExPrecisionSectionSession#exact} 与 {@link ExPrecisionDensity#computeExact} 逐位相同。</li>
 * </ol>
 *
 * <p>
 * 返回 {@code null} 表示本次不提供快判：参数超出实现方自己的证明域时一律如此，采样器直接走原来的路径。
 */
public interface ExPrecisionSectionDensity extends ExPrecisionInterpolatedDensity {

    /**
     * 为一个 section 打开会话。角点坐标由实现方按 {@code origin + 格号 * 边长} 铺，不得经过 double。
     *
     * @param originX    该段最小角的绝对 X
     * @param originY    该段最小角的绝对 Y
     * @param originZ    该段最小角的绝对 Z
     * @param cellWidth  水平两轴的边长，方块
     * @param cellHeight 竖直轴的边长，方块
     * @return 会话，或 {@code null} 表示走完整路径
     */
    ExPrecisionSectionSession openSession(Int1024 originX, Int1024 originY, Int1024 originZ, int cellWidth,
            int cellHeight);

    /** 精确批次可以有比认证会话更宽的适用域。 */
    default ExPrecisionSectionSession openExactSession(Int1024 originX, Int1024 originY, Int1024 originZ,
            int cellWidth, int cellHeight) {
        return this.openSession(originX, originY, originZ, cellWidth, cellHeight);
    }
}
