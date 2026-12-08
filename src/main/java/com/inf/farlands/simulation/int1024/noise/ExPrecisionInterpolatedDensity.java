package com.inf.farlands.simulation.int1024.noise;

/**
 * 可走格点插值的精确密度标记，与 {@link InterpolatedDensity} 对称。
 *
 * <p>
 * 标记者由 {@code ExPrecisionCellSampler} 走角点加三线性插值，未标记者由 {@code ExPrecisionSampler} 逐块求值。
 * 标记本身不改值，也不改 {@code computeExact} 的语义，只描述消费侧应当如何采样它。
 *
 * <p>
 * 两个标记可以同时实现。填充器的判据顺序是精确在前，所以同时实现的类会走精确支。
 */
public interface ExPrecisionInterpolatedDensity extends ExPrecisionDensity {
}
