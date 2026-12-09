package com.inf.farlands.simulation.int1024.noise;

import love.crysh.long2.binaries.binary1280.Binary1280;
import love.crysh.long2.ints.Int1024;

/**
 * 可分解的精确密度：最终值 = 「与 y 无关的一项」与「其余各项」的合成。
 *
 * <p>
 * 存在的理由只有一个：采样器需要对一段的 75 个角点求值，而其中与 y 无关的那一项在 25 个 (x, z) 上只有一份。把它
 * 拆出来之后，采样器可以按 (i, k) 惰性算一次、由三个 j 复用；同时先用区间做 cell 分类，分类成立时那一项一次都
 * 不必算。
 *
 * <p>
 * 契约：
 *
 * <ol>
 * <li>{@link #combine} 的结果与 {@link #computeExact} 逐位相同，只要三项输入同源。</li>
 * <li>{@link #computeSeparable} 的入参只有 (x, z)，不得读 y。</li>
 * <li>{@link #combineBounds} 给出的区间必须包住 {@link #combine} 在那一项取遍全值域时的真实结果。宁可宽，不可窄。</li>
 * </ol>
 *
 * <p>
 * 第三条只承诺「包住」，不承诺紧。采样器把区间当判据：只有八个角点的区间同号才整格落定，所以宽一点只是少判几格，
 * 不会判错。
 */
public interface ExPrecisionSeparableDensity extends ExPrecisionInterpolatedDensity {

    /** 与 y 无关的那一项，按 (x, z) 求值。 */
    Binary1280 computeSeparable(Int1024 x, Int1024 z);

    /** 其余各项，按 (x, y, z) 求值。不含与 y 无关的那一项。 */
    Binary1280 computeRemaining(Int1024 x, Int1024 y, Int1024 z);

    /** 合成最终密度。与 {@link #computeExact} 逐位相同。 */
    Binary1280 combine(Binary1280 remaining, Binary1280 separable, Int1024 y);

    /**
     * 合成结果的区间，与 y 无关的那一项取遍它自己的整个值域。下界写入 {@code out[0]}，上界写入 {@code out[1]}。
     */
    void combineBounds(Binary1280 remaining, Int1024 y, Binary1280[] out);
}
