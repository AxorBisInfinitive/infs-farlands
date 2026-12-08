package com.inf.farlands.simulation.int1024.noise;

import love.crysh.long2.binaries.binary1280.Binary1280;
import love.crysh.long2.ints.Int1024;

/**
 * 1280 位精度的密度函数，与 {@link Density} 同构，只有值域不同。
 *
 * <p>
 * 三个 default 是给旧调用方的桥：走 {@link #compute} 就回到 double，精度随之回到 53 位。要保住精度，消费方必须先
 * 认出本接口再走精确路径，例如填充器用 {@code instanceof} 分派，不能用 {@link Density} 的入口。
 *
 * <p>
 * 精确性不是逐节点的：整条链都实现本接口，从坐标到值才全程不落回 double。任何一环退回 {@link Density} 的桥，
 * 那一段之后就是 double 精度。坐标侧不需要桥，{@code Binary1280.of(love.crysh.long2.Int)} 能接收 {@link Int1024}，
 * 所以方块坐标可以无损进 1280 位。
 *
 * <p>
 * {@link #mapAll} 不由本接口给出实现。模拟层的密度链没有 visitor 调用方，实现类按 {@code return this} 处理即可。
 *
 * <p>
 * 本接口不承诺「无舍入」：1280 位仍然会舍入，只是位宽远大于 double。精度够不够由实现类按自己的值域判断。
 */
public interface ExPrecisionDensity extends Density {

    /** 该点密度的 1280 位值。 */
    Binary1280 computeExact(Int1024 x, Int1024 y, Int1024 z);

    /** 下界，1280 位。 */
    Binary1280 minExact();

    /** 上界，1280 位。 */
    Binary1280 maxExact();

    /** 桥：旧调用方拿到的仍是 double，精度到此为止。 */
    @Override
    default double compute(Int1024 x, Int1024 y, Int1024 z) {
        return this.computeExact(x, y, z).toDouble();
    }

    @Override
    default double minValue() {
        return this.minExact().toDouble();
    }

    @Override
    default double maxValue() {
        return this.maxExact().toDouble();
    }
}
