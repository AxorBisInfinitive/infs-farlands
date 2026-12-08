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
}
