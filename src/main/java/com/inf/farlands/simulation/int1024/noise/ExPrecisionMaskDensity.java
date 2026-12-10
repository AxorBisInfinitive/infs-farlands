package com.inf.farlands.simulation.int1024.noise;

import love.crysh.long2.ints.Int1024;

/**
 * 能直接给出逐体素材料掩码的精确密度，是 {@link ExPrecisionSectionDensity} 的加强。
 *
 * <p>
 * 会话给出的是角点区间，采样器仍要自己做插值；掩码给出的是「这一格的材料已经能定下来」的结论，采样器只负责落块。掩码
 * 路径因此可以跳过整格的插值，只对未决体素走精确路径。
 *
 * <p>
 * 三条契约，与会话同源：
 *
 * <ol>
 * <li>{@code decided} 为真的位置，材料必须与完整求值一致；{@code solid} 为真表示正侧。</li>
 * <li>数组下标是段内坐标 {@code ((x * 16) + y) * 16 + z}，全部 4096 个位置都要被赋值。</li>
 * <li>返回真时必须同时是 {@link #openSession} 的成功者：掩码路径的未决体素要靠会话的
 * {@link ExPrecisionSectionSession#exact} 补齐。</li>
 * </ol>
 *
 * <p>
 * 返回假表示这一次不给掩码，采样器退回会话路径。判断依据由实现方定，例如坐标超出证明域、冻结阶数不足、参数被拒绝。
 */
public interface ExPrecisionMaskDensity extends ExPrecisionSectionDensity {

    /**
     * 填一段的材料掩码。
     *
     * @param originX    该段最小角的绝对 X
     * @param originY    该段最小角的绝对 Y
     * @param originZ    该段最小角的绝对 Z
     * @param cellWidth  水平两轴的边长，方块
     * @param cellHeight 竖直轴的边长，方块
     * @param decided    出参：该体素的材料是否已定
     * @param solid      出参：已定且为正侧时为真
     * @return 是否给出了掩码
     */
    boolean mask(Int1024 originX, Int1024 originY, Int1024 originZ, int cellWidth, int cellHeight,
            boolean[] decided, boolean[] solid);

    /** 允许掩码和精确补算共用该段会话。 */
    default boolean mask(ExPrecisionSectionSession session, Int1024 originX, Int1024 originY, Int1024 originZ,
            int cellWidth, int cellHeight, boolean[] decided, boolean[] solid) {
        return this.mask(originX, originY, originZ, cellWidth, cellHeight, decided, solid);
    }
}
