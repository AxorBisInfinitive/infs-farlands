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

    /** 每个体素都需要精确密度时返回真，直接求角点和插值。 */
    default boolean requiresExactValues() {
        return false;
    }

    /**
     * 一格的落点，材料已由判据定下，手上没有真实密度。
     *
     * <p>
     * 与 {@link #acceptCell} 是「逐体素」对「整格」：两者都只拿一个布尔，实现方按自己的材料规则把它落成方块，不得假设
     * 「实心就是某一种方块」，含水层可能给出水或岩浆。默认不接管，返回 {@code false}，调用方退回精确路径逐体素送
     * {@link #accept}。
     *
     * <p>
     * <b>不得依赖密度的幅值。</b>本入口手上只有符号相同的代表值，真实密度不在参数里。含水层若要拿幅值做算术，例如
     * 比较两条密度或按梯度求液位，必须在自己这一层拒收本入口，退回精确路径。
     *
     * @param x     绝对 X
     * @param y     绝对 Y
     * @param z     绝对 Z
     * @param solid 该体素是否落在正侧
     * @return 是否已接管
     */
    default boolean acceptDecided(Int1024 x, Int1024 y, Int1024 z, boolean solid) {
        return false;
    }

    /**
     * 一个 cell 内全部体素同判时的一次性写入。
     *
     * <p>
     * {@code solid} 不是「密度为正」，而是<b>消费方自己的判据在这整格上恒定</b>：调用方已用
     * {@code value.toDouble() > 0} 这个门槛证明该格每个体素的结果都与 {@code solid} 一致。所以实现方必须按自己的材料
     * 规则把这个结论落下去，不得再假设「实心就是某一种方块」：含水层可能给出水或岩浆。
     *
     * <p>
     * 实现在这里拿不到逐体素的真实密度，所以材料的选取只能依据这个布尔值。判据里那个 {@code toDouble} 已经把
     * {@code 2^-1075} 以下的正值折成零，调用方按同一门槛判定，两边因此不会分居零的两侧。
     *
     * <p>
     * 默认不接管，返回 {@code false}，调用方退回精确路径，也就是补出真值再逐体素送 {@link #accept}。任何不知道本入口
     * 的实现都不受影响，也不会被灌入代表值。
     *
     * @param originX    该格最小角的绝对 X
     * @param originY    该格最小角的绝对 Y
     * @param originZ    该格最小角的绝对 Z
     * @param cellWidth  横竖两轴的边长，方块
     * @param cellHeight 竖直轴的边长，方块
     * @param solid      该格全部体素是否都落在正侧
     * @return 是否已接管
     */
    default boolean acceptCell(Int1024 originX, Int1024 originY, Int1024 originZ, int cellWidth, int cellHeight,
            boolean solid) {
        return false;
    }
}
