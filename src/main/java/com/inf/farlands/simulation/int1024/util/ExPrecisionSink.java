package com.inf.farlands.simulation.int1024.util;

import love.crysh.long2.binaries.binary1280.Binary1280;
import love.crysh.long2.ints.Int1024;

/**
 * 一格的精确输出，与 {@link Sink} 只差值类型。
 *
 * <p>
 * 不扩 {@link Sink}：它是只有一个抽象方法的函数式接口，补一个重载会破坏 {@code Sampler} 与 {@code CellSampler}
 * 既有的 lambda 调用点。两个入口分开，旧路径零改动。
 *
 * <p>
 * 坐标仍是绝对方块坐标，换算段内下标由写入方做，与本层无关。
 */
@FunctionalInterface
public interface ExPrecisionSink {

    void accept(Int1024 x, Int1024 y, Int1024 z, Binary1280 value);

    /**
     * 一个 cell 内全部体素同号时的一次性写入。{@code solid} 为真表示该格密度恒为正，为假表示恒非正。
     *
     * <p>
     * <b>代表值只保证符号。</b> 实现在这里拿不到真实密度，只能按符号选材料，所以消费方不得让材料依赖密度的幅值。
     * 现有的两个含水层都只做符号判定，满足这条；将来若有含水层要读幅值，就不能走这个入口。
     *
     * <p>
     * 默认不接管，返回 {false}，调用方退回逐体素。这样任何不知道本入口的 sink 都不受影响。
     *
     * @param originX    该格最小角的绝对 X
     * @param originY    该格最小角的绝对 Y
     * @param originZ    该格最小角的绝对 Z
     * @param cellWidth  横竖两轴的边长，方块
     * @param cellHeight 竖直轴的边长，方块
     * @param solid      该格密度是否恒为正
     * @return 是否已接管
     */
    default boolean acceptCell(Int1024 originX, Int1024 originY, Int1024 originZ, int cellWidth, int cellHeight,
            boolean solid) {
        return false;
    }
}
