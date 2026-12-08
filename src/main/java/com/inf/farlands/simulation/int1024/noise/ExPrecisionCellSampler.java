package com.inf.farlands.simulation.int1024.noise;

import com.inf.farlands.simulation.int1024.util.ExPrecisionSink;
import com.inf.farlands.simulation.int1024.util.SectionBox;
import love.crysh.long2.binaries.binary1280.Binary1280;
import love.crysh.long2.ints.Int1024;

/**
 * 按 cell 采样、块内三线性插值的 1280 位求值器，与 {@link CellSampler} 同构。
 *
 * <p>
 * 角点只求一次精确密度，块内七次插值全在 1280 位上做，所以精度不是在角点上换来的，而是在插值这一步保住的。
 * 三级顺序是 Y、X、Z，与 {@link CellSampler} 的四个、两个、一个 lerp 逐句对应，顺序不能换。
 *
 * <p>
 * 遍历按 cell 分组，把可提出的插值提出来：四个 Y 插值只依赖本格的 {@code fy}，两个 X 插值只依赖 {@code fx}，
 * 两者都不依赖内层的那一轴。每格的 lerp 数因此从 {@code 7c³} 降到 {@code 4ch + 2cw·ch + cw²·ch}，cell 边长 4 时
 * 是 112 对 448。表达式树不变，所以每个体素的取值逐位相同。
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
 *
 * <p>
 * 成本：三级插值的减法是「每格、每 {@code (格, ly)}、每 {@code (格, ly, lx)}」各一次，最内一轴按步长累加，所以每体素
 * 只剩一次加法。相对逐体素三次乘减，一段省下大部分减法与最内轴的全部乘法。这条路径比 double 版本仍贵一个量级
 * 以上，只在确实需要 1280 位时用。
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

    /** 求满一段：先把角点算进数组，再逐块插值交给 sink。 */
    public static void forEach(ExPrecisionDensity density, SectionBox box, int cellWidth, int cellHeight,
            ExPrecisionSink sink) {
        int cornersX = SECTION_SIZE / cellWidth + 1;
        int cornersY = SECTION_SIZE / cellHeight + 1;
        int cornersZ = cornersX;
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
        farlands$interpolate(cornersX, cornersY, cornersZ, corners, cellWidth, cellHeight, box, sink);
    }

    /**
     * 角点齐备之后的逐格插值。
     *
     * <p>
     * 三级都写成 {@code a + t * (b - a)} 并把差值提出循环：差值只依赖外层下标，同一格内不再重算。Y 级的四个差值每格
     * 一次，X 级的两个每 {@code (格, ly)} 一次，Z 级的一个每 {@code (格, ly, lx)} 一次。减法从每体素三次降到每格
     * 若干次，而三级的乘加都逐位不变。
     *
     * <p>
     * 最内一轴不再逐格乘 t：{@code t} 只取 {@code lz / cellWidth} 这一列值，所以按步长 {@code (z1 - z0) / cellWidth}
     * 累加即可，一步一次加法。这一步会累积舍入，末位与原式可能不同，量级是十几个 1252 位 ulp。
     */
    private static void farlands$interpolate(int cornersX, int cornersY, int cornersZ, Binary1280[] corners,
            int cellWidth, int cellHeight, SectionBox box, ExPrecisionSink sink) {
        Binary1280[] widthFractions = fractions(cellWidth);
        Binary1280[] heightFractions = fractions(cellHeight);
        Binary1280 inverseWidth = Binary1280.ONE.divide(Binary1280.of((long) cellWidth));
        int cellsX = SECTION_SIZE / cellWidth;
        int cellsY = SECTION_SIZE / cellHeight;
        for (int jc = 0; jc < cellsY; jc++) {
            for (int kc = 0; kc < cellsX; kc++) {
                for (int ic = 0; ic < cellsX; ic++) {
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
                    for (int ly = 0; ly < cellHeight; ly++) {
                        Binary1280 fy = heightFractions[ly];
                        Binary1280 valueXZ00 = n000.add(deltaXZ00.multiply(fy));
                        Binary1280 valueXZ10 = n100.add(deltaXZ10.multiply(fy));
                        Binary1280 valueXZ01 = n001.add(deltaXZ01.multiply(fy));
                        Binary1280 valueXZ11 = n101.add(deltaXZ11.multiply(fy));
                        // X 级的两个差值只依赖本格与本 ly。
                        Binary1280 deltaZ0 = valueXZ10.subtract(valueXZ00);
                        Binary1280 deltaZ1 = valueXZ11.subtract(valueXZ01);
                        Int1024 y = box.y(jc * cellHeight + ly);
                        for (int lx = 0; lx < cellWidth; lx++) {
                            Binary1280 fx = widthFractions[lx];
                            Binary1280 valueZ0 = valueXZ00.add(deltaZ0.multiply(fx));
                            Binary1280 valueZ1 = valueXZ01.add(deltaZ1.multiply(fx));
                            Int1024 x = box.x(ic * cellWidth + lx);
                            // Z 级按步长累加：t 取 0、1/cw、2/cw……，步长是 (z1 - z0) / cw。
                            Binary1280 step = valueZ1.subtract(valueZ0).multiply(inverseWidth);
                            Binary1280 value = valueZ0;
                            int localZ = kc * cellWidth;
                            for (int lz = 0; lz < cellWidth; lz++) {
                                sink.accept(x, y, box.z(localZ + lz), value);
                                if (lz != cellWidth - 1) {
                                    value = value.add(step);
                                }
                            }
                        }
                    }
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
