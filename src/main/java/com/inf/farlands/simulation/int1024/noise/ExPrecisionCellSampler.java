package com.inf.farlands.simulation.int1024.noise;

import com.inf.farlands.simulation.int1024.util.ExPrecisionSink;
import com.inf.farlands.simulation.int1024.util.SectionBox;
import love.crysh.long2.binaries.binary1280.Binary1280;
import love.crysh.long2.ints.Int1024;

/**
 * 按 cell 采样、块内三线性插值的 1280 位求值器，与 {@link CellSampler} 同构。
 *
 * <p>
 * 角点只求一次精确密度，块内插值全在 1280 位上做，所以精度不是在角点上换来的，而是在插值这一步保住的。
 * 三级顺序是 Y、X、Z，与 {@link CellSampler} 逐句对应，顺序不能换。
 *
 * <p>
 * 三条快速路径，都只在密度自己声明能力时启用：
 *
 * <ul>
 * <li><b>分解复用。</b> 密度实现 {@link ExPrecisionSeparableDensity} 时，「与 y 无关的一项」在 25 个 (x, z) 上只有
 * 一份，按 (i, k) 惰性求值后由三个 j 复用。</li>
 * <li><b>整格落定。</b> 同上，先用区间把八个角点夹住；八个角点的区间同为正或同为非正时，整格的值域不可能跨零，
 * 直接交给 {@link ExPrecisionSink#acceptCell}，或按代表值逐体素写。</li>
 * <li><b>区间不成立时才精确。</b> 分类不成立的格才把八个角点的精确值补出来并插值，所以 depth 那一项在绝大多数格上
 * 一次都不算。</li>
 * </ul>
 *
 * <p>
 * 凸性是整格落定的依据：插值权重是原始分数 {@code lx / cellWidth}，落在 {@code [0, 1]}，{@code 1 - t} 与 {@code t}
 * 非负且和为 1，所以格内每个体素值是八个角点的凸组合，落在八个角点区间构成的区间包内。前提是角点值本身都落在
 * 各自的区间里，这由 {@link ExPrecisionSeparableDensity#combineBounds} 的契约保证。
 *
 * <p>
 * 与 {@link CellSampler} 唯一的行为差别是写入段的顺序：这里按 cell 遍历，那边按 y、z、x 遍历。每格仍只写一次，
 * 段内容一致，但调色板的插入顺序可能不同，序列化字节因此可能与旧版不同。
 *
 * <p>
 * 分数不进 double：{@code offset / cell} 在 1280 位里算，分母是段内整数，二进制可表示时精确。分数表每段建一次，
 * 长度不超过 16。
 *
 * <p>
 * 前置条件是 {@code 16 % cellWidth == 0} 且 {@code 16 % cellHeight == 0}，见 {@link #supports}。不成立时由调用方
 * 退回逐块求值，本类不做补偿。
 */
public final class ExPrecisionCellSampler {

    /** 段边长，方块。 */
    public static final int SECTION_SIZE = SectionBox.SIZE;

    private ExPrecisionCellSampler() {
    }

    /** 该 cell 网格能否整除一段。判据与 {@link CellSampler#supports} 同一处，不另写一份。 */
    public static boolean supports(int cellWidth, int cellHeight) {
        return CellSampler.supports(cellWidth, cellHeight);
    }

    /** 求满一段：先按密度声明的能力选路径，再逐格插值交给 sink。 */
    public static void forEach(ExPrecisionDensity density, SectionBox box, int cellWidth, int cellHeight,
            ExPrecisionSink sink) {
        int cornersX = SECTION_SIZE / cellWidth + 1;
        int cornersY = SECTION_SIZE / cellHeight + 1;
        int cornersZ = cornersX;
        Binary1280[] widthFractions = fractions(cellWidth);
        Binary1280[] heightFractions = fractions(cellHeight);
        Binary1280 inverseWidth = Binary1280.ONE.divide(Binary1280.of((long) cellWidth));
        if (density instanceof ExPrecisionSeparableDensity separable) {
            farlands$separated(separable, box, cellWidth, cellHeight, cornersX, cornersY, cornersZ,
                    widthFractions, heightFractions, inverseWidth, sink);
            return;
        }
        Binary1280[] corners = new Binary1280[cornersX * cornersY * cornersZ];
        for (int i = 0; i < cornersX; i++) {
            Int1024 x = box.originX().add(Int1024.of((long) i * cellWidth));
            for (int j = 0; j < cornersY; j++) {
                Int1024 y = box.originY().add(Int1024.of((long) j * cellHeight));
                for (int k = 0; k < cornersZ; k++) {
                    Int1024 z = box.originZ().add(Int1024.of((long) k * cellWidth));
                    corners[(i * cornersY + j) * cornersZ + k] = density.computeExact(x, y, z);
                }
            }
        }
        int cellsX = SECTION_SIZE / cellWidth;
        int cellsY = SECTION_SIZE / cellHeight;
        for (int jc = 0; jc < cellsY; jc++) {
            for (int kc = 0; kc < cellsX; kc++) {
                for (int ic = 0; ic < cellsX; ic++) {
                    farlands$fillCell(corners, ic, jc, kc, cornersY, cornersZ, cellWidth, cellHeight, box, sink,
                            widthFractions, heightFractions, inverseWidth);
                }
            }
        }
    }

    /**
     * 可分解密度的两遍走法：先算「其余各项」与区间，再整格判定，最后只对歧义格补精确值。
     *
     * <p>
     * 「与 y 无关的一项」按 (i, k) 惰性求值：只有歧义格才需要它，所以整段都被分类掉时它一次都不算。
     */
    private static void farlands$separated(ExPrecisionSeparableDensity density, SectionBox box, int cellWidth,
            int cellHeight, int cornersX, int cornersY, int cornersZ, Binary1280[] widthFractions,
            Binary1280[] heightFractions, Binary1280 inverseWidth, ExPrecisionSink sink) {
        int count = cornersX * cornersY * cornersZ;
        Binary1280[] remaining = new Binary1280[count];
        Binary1280[] lowBounds = new Binary1280[count];
        Binary1280[] highBounds = new Binary1280[count];
        Binary1280[] bounds = new Binary1280[2];
        for (int i = 0; i < cornersX; i++) {
            Int1024 x = box.originX().add(Int1024.of((long) i * cellWidth));
            for (int j = 0; j < cornersY; j++) {
                Int1024 y = box.originY().add(Int1024.of((long) j * cellHeight));
                for (int k = 0; k < cornersZ; k++) {
                    Int1024 z = box.originZ().add(Int1024.of((long) k * cellWidth));
                    int slot = (i * cornersY + j) * cornersZ + k;
                    Binary1280 base = density.computeRemaining(x, y, z);
                    remaining[slot] = base;
                    density.combineBounds(base, y, bounds);
                    lowBounds[slot] = bounds[0];
                    highBounds[slot] = bounds[1];
                }
            }
        }
        Binary1280[] parts = new Binary1280[cornersX * cornersZ];
        Binary1280[] exact = null;
        int cellsX = SECTION_SIZE / cellWidth;
        int cellsY = SECTION_SIZE / cellHeight;
        for (int jc = 0; jc < cellsY; jc++) {
            for (int kc = 0; kc < cellsX; kc++) {
                for (int ic = 0; ic < cellsX; ic++) {
                    boolean allPositive = true;
                    boolean allNonPositive = true;
                    for (int di = 0; di <= 1; di++) {
                        for (int dj = 0; dj <= 1; dj++) {
                            for (int dk = 0; dk <= 1; dk++) {
                                int slot = ((ic + di) * cornersY + (jc + dj)) * cornersZ + (kc + dk);
                                if (lowBounds[slot].compareTo(Binary1280.ZERO) <= 0) {
                                    allPositive = false;
                                }
                                if (highBounds[slot].compareTo(Binary1280.ZERO) > 0) {
                                    allNonPositive = false;
                                }
                            }
                        }
                    }
                    if (allPositive || allNonPositive) {
                        int baseX = ic * cellWidth;
                        int baseY = jc * cellHeight;
                        int baseZ = kc * cellWidth;
                        boolean handled = sink.acceptCell(box.x(baseX), box.y(baseY), box.z(baseZ), cellWidth,
                                cellHeight, allPositive);
                        if (!handled) {
                            farlands$fillUniform(baseX, baseY, baseZ, cellWidth, cellHeight,
                                    allPositive ? Binary1280.ONE : Binary1280.ONE.negate(), box, sink);
                        }
                        continue;
                    }
                    if (exact == null) {
                        exact = new Binary1280[count];
                    }
                    for (int di = 0; di <= 1; di++) {
                        // 段右、段顶那一圈角点落在段外，不能用 box.x/y/z 取，它们只覆盖 0 到 15。
                        Int1024 x = box.originX().add(Int1024.of((long) (ic + di) * cellWidth));
                        for (int dj = 0; dj <= 1; dj++) {
                            Int1024 y = box.originY().add(Int1024.of((long) (jc + dj) * cellHeight));
                            for (int dk = 0; dk <= 1; dk++) {
                                Int1024 z = box.originZ().add(Int1024.of((long) (kc + dk) * cellWidth));
                                int slot = ((ic + di) * cornersY + (jc + dj)) * cornersZ + (kc + dk);
                                if (exact[slot] != null) {
                                    continue;
                                }
                                int partSlot = (ic + di) * cornersZ + (kc + dk);
                                Binary1280 part = parts[partSlot];
                                if (part == null) {
                                    part = density.computeSeparable(x, z);
                                    parts[partSlot] = part;
                                }
                                exact[slot] = density.combine(remaining[slot], part, y);
                            }
                        }
                    }
                    farlands$fillCell(exact, ic, jc, kc, cornersY, cornersZ, cellWidth, cellHeight, box, sink,
                            widthFractions, heightFractions, inverseWidth);
                }
            }
        }
    }

    /**
     * 一个 cell 的插值。三级都写成 {@code a + t * (b - a)} 并把差值提出循环：Y 级的四个差值每格一次，X 级的两个
     * 每 {@code (格, ly)} 一次，Z 级的一个每 {@code (格, ly, lx)} 一次。
     *
     * <p>
     * 最内一轴不再逐格乘 t：{@code t} 只取 {@code lz / cellWidth} 这一列值，所以按步长
     * {@code (z1 - z0) / cellWidth} 累加即可。这一步会累积舍入，末位与原式可能不同，量级是十几个 1252 位 ulp。
     */
    private static void farlands$fillCell(Binary1280[] corners, int ic, int jc, int kc, int cornersY, int cornersZ,
            int cellWidth, int cellHeight, SectionBox box, ExPrecisionSink sink, Binary1280[] widthFractions,
            Binary1280[] heightFractions, Binary1280 inverseWidth) {
        Binary1280 n000 = at(corners, ic, jc, kc, cornersY, cornersZ);
        Binary1280 n100 = at(corners, ic + 1, jc, kc, cornersY, cornersZ);
        Binary1280 n010 = at(corners, ic, jc + 1, kc, cornersY, cornersZ);
        Binary1280 n110 = at(corners, ic + 1, jc + 1, kc, cornersY, cornersZ);
        Binary1280 n001 = at(corners, ic, jc, kc + 1, cornersY, cornersZ);
        Binary1280 n101 = at(corners, ic + 1, jc, kc + 1, cornersY, cornersZ);
        Binary1280 n011 = at(corners, ic, jc + 1, kc + 1, cornersY, cornersZ);
        Binary1280 n111 = at(corners, ic + 1, jc + 1, kc + 1, cornersY, cornersZ);
        // Y 级的四个差值只依赖本格。
        Binary1280 deltaXZ00 = n010.subtract(n000);
        Binary1280 deltaXZ10 = n110.subtract(n100);
        Binary1280 deltaXZ01 = n011.subtract(n001);
        Binary1280 deltaXZ11 = n111.subtract(n101);
        int baseX = ic * cellWidth;
        int baseY = jc * cellHeight;
        int baseZ = kc * cellWidth;
        for (int ly = 0; ly < cellHeight; ly++) {
            Binary1280 fy = heightFractions[ly];
            Binary1280 valueXZ00 = n000.add(deltaXZ00.multiply(fy));
            Binary1280 valueXZ10 = n100.add(deltaXZ10.multiply(fy));
            Binary1280 valueXZ01 = n001.add(deltaXZ01.multiply(fy));
            Binary1280 valueXZ11 = n101.add(deltaXZ11.multiply(fy));
            // X 级的两个差值只依赖本格与本 ly。
            Binary1280 deltaZ0 = valueXZ10.subtract(valueXZ00);
            Binary1280 deltaZ1 = valueXZ11.subtract(valueXZ01);
            Int1024 y = box.y(baseY + ly);
            for (int lx = 0; lx < cellWidth; lx++) {
                Binary1280 fx = widthFractions[lx];
                Binary1280 valueZ0 = valueXZ00.add(deltaZ0.multiply(fx));
                Binary1280 valueZ1 = valueXZ01.add(deltaZ1.multiply(fx));
                Int1024 x = box.x(baseX + lx);
                Binary1280 step = valueZ1.subtract(valueZ0).multiply(inverseWidth);
                Binary1280 value = valueZ0;
                for (int lz = 0; lz < cellWidth; lz++) {
                    sink.accept(x, y, box.z(baseZ + lz), value);
                    if (lz != cellWidth - 1) {
                        value = value.add(step);
                    }
                }
            }
        }
    }

    /** 整格同号但 sink 不接管时的落点：按代表值逐体素写，符号与真实密度相同。 */
    private static void farlands$fillUniform(int baseX, int baseY, int baseZ, int cellWidth, int cellHeight,
            Binary1280 representative, SectionBox box, ExPrecisionSink sink) {
        for (int ly = 0; ly < cellHeight; ly++) {
            Int1024 y = box.y(baseY + ly);
            for (int lx = 0; lx < cellWidth; lx++) {
                Int1024 x = box.x(baseX + lx);
                for (int lz = 0; lz < cellWidth; lz++) {
                    sink.accept(x, y, box.z(baseZ + lz), representative);
                }
            }
        }
    }

    private static Binary1280 at(Binary1280[] corners, int i, int j, int k, int cornersY, int cornersZ) {
        return corners[(i * cornersY + j) * cornersZ + k];
    }

    /** 段内每个偏移量的分数：{@code offset / cell}，分母是小于等于 16 的整数。 */
    private static Binary1280[] fractions(int cell) {
        Binary1280 divisor = Binary1280.of((long) cell);
        Binary1280[] out = new Binary1280[cell];
        for (int offset = 0; offset < cell; offset++) {
            out[offset] = Binary1280.of((long) offset).divide(divisor);
        }
        return out;
    }
}
