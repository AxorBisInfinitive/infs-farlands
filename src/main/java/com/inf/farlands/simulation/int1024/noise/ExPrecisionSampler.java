package com.inf.farlands.simulation.int1024.noise;

import com.inf.farlands.simulation.int1024.util.ExPrecisionSink;
import com.inf.farlands.simulation.int1024.util.SectionBox;
import love.crysh.long2.ints.Int1024;

/**
 * 按盒遍历方块，逐格做 1280 位求值，与 {@link Sampler} 同形。
 *
 * <p>
 * 本类只做三件事：按 y、z、x 的顺序推进坐标，把坐标交给 {@link ExPrecisionDensity}，把返回值交给
 * {@link ExPrecisionSink}。不做算术、不做截断、不做插值、不改密度符号，所以它是透明的。
 *
 * <p>
 * 逐块路径每段要 4096 次精确密度求值，只在密度便宜或需要逐格核对时用；常规生产走
 * {@link ExPrecisionCellSampler}，那边是角点求值加插值。
 */
public final class ExPrecisionSampler {

    private ExPrecisionSampler() {
    }

    public static void forEach(ExPrecisionDensity density, SectionBox box, ExPrecisionSink sink) {
        for (int localY = 0; localY < SectionBox.SIZE; localY++) {
            Int1024 y = box.y(localY);
            for (int localZ = 0; localZ < SectionBox.SIZE; localZ++) {
                Int1024 z = box.z(localZ);
                for (int localX = 0; localX < SectionBox.SIZE; localX++) {
                    Int1024 x = box.x(localX);
                    sink.accept(x, y, z, density.computeExact(x, y, z));
                }
            }
        }
    }
}
