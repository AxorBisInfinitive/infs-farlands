package com.inf.farlands.simulation.int1024.noise;

import com.inf.farlands.FarlandsConfig;
import com.inf.farlands.InfsFarlands;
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
 * <li><b>整格落定。</b> 同上，先用区间把八个角点夹住；八个角点在消费方的判据下结论恒定时，整格直接交给
 * {@link ExPrecisionSink#acceptCell}。sink 不接管就退回精确路径，不灌代表值：代表值只对「材料只看符号」的实现成立，
 * 而这是 sink 自己的事，本层不替它假设。</li>
 * <li><b>区间不成立时才精确。</b> 分类不成立或 sink 不收的格才把八个角点的精确值补出来并插值，所以 depth 那一项在
 * 绝大多数格上一次都不算。</li>
 * </ul>
 *
 * <p>
 * 凸性只对实数成立，实现不是精确的凸组合：Y 与 X 每级是「减、乘、加」三次舍入，Z 那一路按同一个舍入后的步长累加，
 * 误差可以把内部值推到门槛的另一侧。所以整格判定要给角点包络补一个舍入余量 {@code E}，两端各再挪一个 ulp：
 *
 * <pre>
 * E = max|角点包络端点| * 2^-1240
 * lo = RN(L - E).nextDown()      hi = RN(H + E).nextUp()
 * lo &gt; 2^-1075 判正            hi &lt;= 2^-1075 判非正
 * </pre>
 *
 * <p>
 * {@code E} 盖住的是 {@code 64 * ulp(16S)}：Y 与 X 两级各 {@code 3η} 到 {@code 6η}，Z 的步长相对误差加
 * {@code n <= 15} 次递推不超过 {@code 37η}，取 {@code 64η} 留余量；{@code S} 是包络的正规二次幂，{@code η} 是
 * {@code ulp(16S)}。宽 8 的反例是：门槛上方相邻数间隔 {@code U}，低侧四角取 {@code B + 6U}、高侧四角取
 * {@code B + U}，步长精确为 {@code -5U/8}，累加到 {@code lz = 6} 时正好落在 {@code B} 上，而八个角点都严格高于
 * {@code B}。
 *
 * <p>
 * 判据门槛不是零：消费方拿到的是 {@code value.toDouble()}，而有限数的 {@code toDouble()} 为正恰好等价于
 * {@code value > 2^-1075}，因为 {@code 2^-1075} 正落在 0 与最小次正规之间、舍入取偶后归零。拿零当门槛会把
 * {@code 2^-1075} 量级的正密度判成实心，而消费方判它为空。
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

    /**
     * 整格落定的判据门槛，{@code 2^-1075}。
     *
     * <p>
     * 消费方按 {@code value.toDouble() > 0} 判材料，而二元浮点的最小次正规是 {@code 2^-1074}：{@code 2^-1075} 恰在
     * 0 与它之间，取偶后归零，所以「{@code toDouble()} 为正」等价于「{@code value > 2^-1075}」。二次幂可精确表示。
     */
    private static final Binary1280 POSITIVE_THRESHOLD = Binary1280.scalb(Binary1280.ONE, -1075L);

    /**
     * 插值舍入余量的指数，{@code E = 角点包络最大绝对值 * 2^-1240}。
     *
     * <p>
     * 要盖住的量是 {@code 64 * ulp(16S)}，其中 {@code S} 是不小于包络端点的正规二次幂。包络最大绝对值
     * {@code A} 落在 {@code [S/2, S]}，所以 {@code A * 2^-1240 >= 2^(e-1-1240) = 2^(e-1241)}，恰好够，乘二次幂精确。
     * 若换成精确的 {@code 2^(e-1241)} 还要先求 {@code S} 的指数，这里用略宽一档换掉那次求值。
     */
    private static final long MARGIN_EXPONENT = -1240L;

    /** 每格最多几轮「读区间、判一次、推进一次」。用尽即走完整路径。 */
    private static final int CERTIFY_ROUNDS = 5;

    private static final CellFractions[] CELL_FRACTIONS = prepareCellFractions();

    private record CellFractions(Binary1280[] values, Binary1280 inverse) {
    }

    /** 临时读数，用完删除：每多少段打一行累计量。 */
    private static final long REPORT_EVERY = 64L;

    /**
     * 临时读数，用完删除。六个计数器在同一个锁里一起加。
     *
     * <p>
     * 填充任务跑在 {@code farlands-sim} 池上，多个线程会同时进出 {@code farlands$certified}。逐字段用 {@code AtomicLong}
     * 只能保证每个数自身不丢，保证不了它们的组合是同一次读取：窗口里可能有一段的格数已加、区间次数还没加。要让
     * {@code certified} 加 {@code fallback} 恰好等于段数乘每段格数，六个值必须一次落定，所以用一把锁。
     *
     * <p>
     * 每段只进一次锁，量级是每秒百余次，代价可以忽略。
     */
    private static long SECTIONS;
    private static long CERTIFIED_CELLS;
    private static long FALLBACK_CELLS;
    private static long BOUNDS_CALLS;
    private static long REVEALS;
    private static long EXACT_CALLS;

    /** 临时读数，用完删除：掩码路径的段数、已决体素数、需要精确补齐的格数。 */
    private static long MASK_SECTIONS;
    private static long MASK_DECIDED;
    private static long MASK_UNDECIDED_CELLS;

    private ExPrecisionCellSampler() {
    }

    /** 该 cell 网格能否整除一段。判据与 {@link CellSampler#supports} 同一处，不另写一份。 */
    public static boolean supports(int cellWidth, int cellHeight) {
        return CellSampler.supports(cellWidth, cellHeight);
    }

    /** 求满一段：先按密度声明的能力选路径，再逐格插值交给 sink。 */
    public static void forEach(ExPrecisionDensity density, SectionBox box, int cellWidth, int cellHeight,
            ExPrecisionSink sink) {
        farlands$forEach(density, box, cellWidth, cellHeight, sink, sink.requiresExactValues());
    }

    /** 逐体素交付精确密度，绕过材料掩码与认证。角点和插值的舍入顺序与通常路径相同。 */
    public static void forEachExact(ExPrecisionDensity density, SectionBox box, int cellWidth, int cellHeight,
            ExPrecisionSink sink) {
        farlands$forEach(density, box, cellWidth, cellHeight, sink, true);
    }

    private static void farlands$forEach(ExPrecisionDensity density, SectionBox box, int cellWidth, int cellHeight,
            ExPrecisionSink sink, boolean exactOnly) {
        int cornersX = SECTION_SIZE / cellWidth + 1;
        int cornersY = SECTION_SIZE / cellHeight + 1;
        int cornersZ = cornersX;
        CellFractions widthGrid = cellFractions(cellWidth);
        Binary1280[] widthFractions = widthGrid.values();
        Binary1280[] heightFractions = cellFractions(cellHeight).values();
        Binary1280 inverseWidth = widthGrid.inverse();
        if (!exactOnly) {
            if (density instanceof ExPrecisionSectionDensity provider) {
                ExPrecisionSectionSession session = provider.openSession(box.originX(), box.originY(), box.originZ(),
                        cellWidth, cellHeight);
                if (session != null) {
                    if (density instanceof ExPrecisionMaskDensity masked
                            && farlands$masked(masked, session, box, cellWidth, cellHeight, cornersX, cornersY,
                                    cornersZ, widthFractions, heightFractions, inverseWidth, sink)) {
                        return;
                    }
                    farlands$certified(session, box, cellWidth, cellHeight, cornersX, cornersY, cornersZ,
                            widthFractions, heightFractions, inverseWidth, sink);
                    return;
                }
            }
            if (density instanceof ExPrecisionSeparableDensity separable) {
                farlands$separated(separable, box, cellWidth, cellHeight, cornersX, cornersY, cornersZ,
                        widthFractions, heightFractions, inverseWidth, sink);
                return;
            }
        }
        Binary1280[] corners = farlands$exactCorners(density, box, cellWidth, cellHeight, cornersX, cornersY,
                exactOnly);
        farlands$fillExact(corners, box, cellWidth, cellHeight, cornersX, cornersY, sink, widthFractions,
                heightFractions, inverseWidth);
    }

    private static Binary1280[] farlands$exactCorners(ExPrecisionDensity density, SectionBox box, int cellWidth,
            int cellHeight, int cornersX, int cornersY, boolean useProviders) {
        Binary1280[] corners = new Binary1280[cornersX * cornersY * cornersX];
        if (useProviders && density instanceof ExPrecisionSectionDensity provider) {
            ExPrecisionSectionSession session = provider.openExactSession(box.originX(), box.originY(), box.originZ(),
                    cellWidth, cellHeight);
            if (session != null) {
                session.exactCorners(null, corners);
                return corners;
            }
        }
        ExPrecisionSeparableDensity separable = useProviders && density instanceof ExPrecisionSeparableDensity split
                ? split : null;
        Binary1280[] horizontal = separable == null ? null : new Binary1280[cornersX * cornersX];
        for (int i = 0; i < cornersX; i++) {
            Int1024 x = box.originX().add(Int1024.of((long) i * cellWidth));
            for (int j = 0; j < cornersY; j++) {
                Int1024 y = box.originY().add(Int1024.of((long) j * cellHeight));
                for (int k = 0; k < cornersX; k++) {
                    Int1024 z = box.originZ().add(Int1024.of((long) k * cellWidth));
                    int slot = (i * cornersY + j) * cornersX + k;
                    if (separable == null) {
                        corners[slot] = density.computeExact(x, y, z);
                    } else {
                        Binary1280 remaining = separable.computeRemaining(x, y, z);
                        int xzSlot = i * cornersX + k;
                        Binary1280 part = horizontal[xzSlot];
                        if (part == null) {
                            part = separable.computeSeparable(x, z);
                            horizontal[xzSlot] = part;
                        }
                        corners[slot] = separable.combine(remaining, part, y);
                    }
                }
            }
        }
        return corners;
    }

    private static void farlands$fillExact(Binary1280[] corners, SectionBox box, int cellWidth, int cellHeight,
            int cornersX, int cornersY, ExPrecisionSink sink, Binary1280[] widthFractions,
            Binary1280[] heightFractions, Binary1280 inverseWidth) {
        int cellsX = cornersX - 1;
        int cellsY = cornersY - 1;
        // 单列时没有相邻水平格可复用，直接写格。
        Binary1280[] yValues = cellsX > 1 ? new Binary1280[cellHeight * cornersX * cornersX] : null;
        Binary1280[] xValues = cellsX > 1 ? new Binary1280[cellHeight * SECTION_SIZE * cornersX] : null;
        for (int jc = 0; jc < cellsY; jc++) {
            if (cellsX == 1) {
                farlands$fillCell(corners, 0, jc, 0, cornersY, cornersX, cellWidth, cellHeight, box, sink,
                        widthFractions, heightFractions, inverseWidth, null);
                continue;
            }
            farlands$interpolateSlab(corners, cornersX, cornersY, jc, cellWidth, cellHeight,
                    widthFractions, heightFractions, yValues, xValues);
            for (int kc = 0; kc < cellsX; kc++) {
                for (int ic = 0; ic < cellsX; ic++) {
                    int baseX = ic * cellWidth;
                    int baseZ = kc * cellWidth;
                    for (int ly = 0; ly < cellHeight; ly++) {
                        int y = jc * cellHeight + ly;
                        for (int lx = 0; lx < cellWidth; lx++) {
                            int x = baseX + lx;
                            int slot = (ly * SECTION_SIZE + x) * cornersX + kc;
                            farlands$writeRow(xValues[slot], xValues[slot + 1], inverseWidth,
                                    cellWidth, box, sink, x, y, baseZ, null);
                        }
                    }
                }
            }
        }
    }

    /** 同一层相邻格共用 Y 边与 X 面，只缓存原式已经舍入的结果。 */
    private static void farlands$interpolateSlab(Binary1280[] corners, int cornersX, int cornersY, int cellY,
            int cellWidth, int cellHeight, Binary1280[] widthFractions, Binary1280[] heightFractions,
            Binary1280[] yValues, Binary1280[] xValues) {
        int yStride = cornersX * cornersX;
        for (int i = 0; i < cornersX; i++) {
            for (int k = 0; k < cornersX; k++) {
                Binary1280 start = at(corners, i, cellY, k, cornersY, cornersX);
                Binary1280 delta = at(corners, i, cellY + 1, k, cornersY, cornersX).subtract(start);
                int slot = i * cornersX + k;
                for (int ly = 0; ly < cellHeight; ly++) {
                    yValues[ly * yStride + slot] = start.add(delta.multiply(heightFractions[ly]));
                }
            }
        }
        for (int ly = 0; ly < cellHeight; ly++) {
            for (int i = 0; i < cornersX - 1; i++) {
                for (int k = 0; k < cornersX; k++) {
                    int edge = ly * yStride + i * cornersX + k;
                    Binary1280 start = yValues[edge];
                    Binary1280 delta = yValues[edge + cornersX].subtract(start);
                    int face = (ly * SECTION_SIZE + i * cellWidth) * cornersX + k;
                    for (int lx = 0; lx < cellWidth; lx++) {
                        xValues[face + lx * cornersX] = start.add(delta.multiply(widthFractions[lx]));
                    }
                }
            }
        }
    }

    /**
     * 会话路径：按角点区间整格认证，证不出就退回完整求值。
     *
     * <p>认证成功的格交给 {@link ExPrecisionSink#acceptCell}，被拒或证不出的格用精确角点插值。
     *
     * <p>
     * 预算是两道：每格最多 {@link #CERTIFY_ROUNDS} 轮，整段最多 {@code 4 * 角点数} 次推进。两道上限都在
     * {@link ExPrecisionSectionSession} 的「推进必有进展」前提下一同保证终止。
     */
    private static void farlands$certified(ExPrecisionSectionSession session, SectionBox box, int cellWidth,
            int cellHeight, int cornersX, int cornersY, int cornersZ, Binary1280[] widthFractions,
            Binary1280[] heightFractions, Binary1280 inverseWidth, ExPrecisionSink sink) {
        int cornerCount = cornersX * cornersY * cornersZ;
        int budget = 4 * cornerCount;
        int certifiedCells = 0;
        int fallbackCells = 0;
        long boundsCalls = 0L;
        long reveals = 0L;
        long exactCalls = 0L;
        Binary1280[] scratch = new Binary1280[2];
        Binary1280[] exactCorners = new Binary1280[cornerCount];
        int[] slots = new int[8];
        int cellsX = SECTION_SIZE / cellWidth;
        int cellsY = SECTION_SIZE / cellHeight;
        boolean[] pending = session.batchesExactCorners() ? new boolean[cellsX * cellsY * cellsX] : null;
        for (int jc = 0; jc < cellsY; jc++) {
            for (int kc = 0; kc < cellsX; kc++) {
                for (int ic = 0; ic < cellsX; ic++) {
                    int fill = 0;
                    for (int di = 0; di <= 1; di++) {
                        for (int dj = 0; dj <= 1; dj++) {
                            for (int dk = 0; dk <= 1; dk++) {
                                slots[fill++] = ((ic + di) * cornersY + (jc + dj)) * cornersZ + (kc + dk);
                            }
                        }
                    }
                    boolean certified = false;
                    for (int round = 0; round < CERTIFY_ROUNDS; round++) {
                        boolean ordered = true;
                        Binary1280 lowest = null;
                        Binary1280 highest = null;
                        Binary1280 magnitude = Binary1280.ZERO;
                        for (int c = 0; c < 8 && ordered; c++) {
                            boundsCalls++;
                            if (!session.bounds(slots[c], scratch) || !farlands$ordered(scratch[0], scratch[1])) {
                                ordered = false;
                                break;
                            }
                            if (lowest == null || scratch[0].compareTo(lowest) < 0) {
                                lowest = scratch[0];
                            }
                            if (highest == null || scratch[1].compareTo(highest) > 0) {
                                highest = scratch[1];
                            }
                            Binary1280 lowMagnitude = Binary1280.abs(scratch[0]);
                            Binary1280 highMagnitude = Binary1280.abs(scratch[1]);
                            if (lowMagnitude.compareTo(magnitude) > 0) {
                                magnitude = lowMagnitude;
                            }
                            if (highMagnitude.compareTo(magnitude) > 0) {
                                magnitude = highMagnitude;
                            }
                        }
                        if (ordered) {
                            Binary1280 margin = Binary1280.scalb(magnitude, MARGIN_EXPONENT);
                            Binary1280 lower = lowest.subtract(margin).nextDown();
                            Binary1280 upper = highest.add(margin).nextUp();
                            boolean allPositive = lower.compareTo(POSITIVE_THRESHOLD) > 0;
                            boolean allNonPositive = upper.compareTo(POSITIVE_THRESHOLD) <= 0;
                            if ((allPositive || allNonPositive)
                                    && sink.acceptCell(box.x(ic * cellWidth), box.y(jc * cellHeight),
                                            box.z(kc * cellWidth), cellWidth, cellHeight, allPositive)) {
                                certified = true;
                                break;
                            }
                        }
                        if (budget <= 0) {
                            break;
                        }
                        boolean progress = false;
                        for (int c = 0; c < 8 && budget > 0; c++) {
                            if (session.advance(slots[c])) {
                                progress = true;
                                budget--;
                                reveals++;
                            }
                        }
                        if (!progress) {
                            break;
                        }
                    }
                    if (certified) {
                        certifiedCells++;
                        continue;
                    }
                    fallbackCells++;
                    if (pending != null) {
                        pending[(jc * cellsX + kc) * cellsX + ic] = true;
                        continue;
                    }
                    for (int c = 0; c < 8; c++) {
                        exactCalls++;
                        exactCorners[slots[c]] = session.exact(slots[c]);
                    }
                    farlands$fillCell(exactCorners, ic, jc, kc, cornersY, cornersZ, cellWidth, cellHeight, box,
                            sink, widthFractions, heightFractions, inverseWidth, null);
                }
            }
        }
        if (pending != null && fallbackCells != 0) {
            exactCalls = farlands$fillPending(session, exactCorners, pending, fallbackCells, null, box, sink,
                    cornersX, cornersY, cellWidth, cellHeight, widthFractions, heightFractions, inverseWidth);
        }
        farlands$recordSection(certifiedCells, fallbackCells, boundsCalls, reveals, exactCalls);
    }

    /**
     * 掩码路径：密度直接给出逐体素材料，未决体素回落到会话的精确角点。
     *
     * <p>
     * 返回 {@code false} 表示这次没有掩码可用，调用方继续走会话路径。返回 {@code true} 表示整段已写完：已决体素交给
     * {@link ExPrecisionSink#acceptDecided}，未决体素由精确角点经 {@code farlands$fillCell} 的跳过变体写入。
     *
     * <p>
     * sink 拒收某个已决体素时把它改回未决，而不是整段放弃：材料规则由 sink 定，本层不替它假设。
     *
     * <p>
     * 掩码与精确补齐可以使用同一份会话。
     */
    private static boolean farlands$masked(ExPrecisionMaskDensity density, ExPrecisionSectionSession session,
            SectionBox box, int cellWidth,
            int cellHeight, int cornersX, int cornersY, int cornersZ, Binary1280[] widthFractions,
            Binary1280[] heightFractions, Binary1280 inverseWidth, ExPrecisionSink sink) {
        int voxels = SECTION_SIZE * SECTION_SIZE * SECTION_SIZE;
        boolean[] decided = new boolean[voxels];
        boolean[] solid = new boolean[voxels];
        if (!density.mask(session, box.originX(), box.originY(), box.originZ(), cellWidth, cellHeight, decided, solid)) {
            return false;
        }
        long decidedVoxels = 0L;
        for (int x = 0; x < SECTION_SIZE; x++) {
            Int1024 worldX = box.x(x);
            for (int y = 0; y < SECTION_SIZE; y++) {
                Int1024 worldY = box.y(y);
                for (int z = 0; z < SECTION_SIZE; z++) {
                    int index = (x << 8) | (y << 4) | z;
                    if (!decided[index]) {
                        continue;
                    }
                    if (sink.acceptDecided(worldX, worldY, box.z(z), solid[index])) {
                        decidedVoxels++;
                    } else {
                        decided[index] = false;
                    }
                }
            }
        }
        int cellsX = SECTION_SIZE / cellWidth;
        int cellsY = SECTION_SIZE / cellHeight;
        int cellCount = cellsX * cellsY * cellsX;
        int undecidedCells = 0;
        if (decidedVoxels == 0L) {
            undecidedCells = cellCount;
            Binary1280[] corners = new Binary1280[cornersX * cornersY * cornersZ];
            session.exactCorners(null, corners);
            farlands$fillExact(corners, box, cellWidth, cellHeight, cornersX, cornersY, sink, widthFractions,
                    heightFractions, inverseWidth);
        } else if (decidedVoxels < voxels) {
            boolean[] pending = new boolean[cellCount];
            for (int jc = 0; jc < cellsY; jc++) {
                for (int kc = 0; kc < cellsX; kc++) {
                    for (int ic = 0; ic < cellsX; ic++) {
                        if (!farlands$cellDecided(decided, ic, jc, kc, cellWidth, cellHeight)) {
                            pending[(jc * cellsX + kc) * cellsX + ic] = true;
                            undecidedCells++;
                        }
                    }
                }
            }
            Binary1280[] corners = new Binary1280[cornersX * cornersY * cornersZ];
            farlands$fillPending(session, corners, pending, undecidedCells, decided, box, sink,
                    cornersX, cornersY, cellWidth, cellHeight, widthFractions, heightFractions, inverseWidth);
        }
        farlands$recordMask(decidedVoxels, undecidedCells);
        return true;
    }

    /** 收集未决格的角点，一次补值后仍按原顺序插值。 */
    private static int farlands$fillPending(ExPrecisionSectionSession session, Binary1280[] corners,
            boolean[] pending, int pendingCount, boolean[] decided, SectionBox box, ExPrecisionSink sink,
            int cornersX, int cornersY, int cellWidth, int cellHeight, Binary1280[] widthFractions,
            Binary1280[] heightFractions, Binary1280 inverseWidth) {
        if (pendingCount == pending.length && decided == null) {
            session.exactCorners(null, corners);
            farlands$fillExact(corners, box, cellWidth, cellHeight, cornersX, cornersY, sink, widthFractions,
                    heightFractions, inverseWidth);
            return corners.length;
        }
        boolean[] wanted = new boolean[corners.length];
        int cellsX = cornersX - 1;
        int cellsY = cornersY - 1;
        int count = 0;
        for (int jc = 0; jc < cellsY; jc++) {
            for (int kc = 0; kc < cellsX; kc++) {
                for (int ic = 0; ic < cellsX; ic++) {
                    if (!pending[(jc * cellsX + kc) * cellsX + ic]) {
                        continue;
                    }
                    for (int di = 0; di <= 1; di++) {
                        for (int dj = 0; dj <= 1; dj++) {
                            for (int dk = 0; dk <= 1; dk++) {
                                int slot = ((ic + di) * cornersY + (jc + dj)) * cornersX + kc + dk;
                                if (!wanted[slot]) {
                                    wanted[slot] = true;
                                    count++;
                                }
                            }
                        }
                    }
                }
            }
        }
        session.exactCorners(wanted, corners);
        for (int jc = 0; jc < cellsY; jc++) {
            for (int kc = 0; kc < cellsX; kc++) {
                for (int ic = 0; ic < cellsX; ic++) {
                    if (pending[(jc * cellsX + kc) * cellsX + ic]) {
                        farlands$fillCell(corners, ic, jc, kc, cornersY, cornersX, cellWidth, cellHeight, box, sink,
                                widthFractions, heightFractions, inverseWidth, decided);
                    }
                }
            }
        }
        return count;
    }

    /** 该格的体素是否全部已决。 */
    private static boolean farlands$cellDecided(boolean[] decided, int ic, int jc, int kc, int cellWidth,
            int cellHeight) {
        for (int ly = 0; ly < cellHeight; ly++) {
            int y = jc * cellHeight + ly;
            for (int lx = 0; lx < cellWidth; lx++) {
                int x = ic * cellWidth + lx;
                for (int lz = 0; lz < cellWidth; lz++) {
                    if (!decided[(x << 8) | (y << 4) | (kc * cellWidth + lz)]) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /** 临时读数，用完删除：掩码路径的累计量，每 64 段打一行。 */
    private static void farlands$recordMask(long decidedVoxels, long undecidedCells) {
        if (!FarlandsConfig.logStageMetrics) {
            return;
        }
        long[] snapshot;
        synchronized (ExPrecisionCellSampler.class) {
            MASK_SECTIONS++;
            MASK_DECIDED += decidedVoxels;
            MASK_UNDECIDED_CELLS += undecidedCells;
            if (MASK_SECTIONS % REPORT_EVERY != 0L) {
                return;
            }
            snapshot = new long[] { MASK_SECTIONS, MASK_DECIDED, MASK_UNDECIDED_CELLS };
        }
        if (FarlandsConfig.logStageMetrics) {
            InfsFarlands.LOGGER.info("FLSIMEXM secs={} decidedVoxels={} undecidedCells={}", snapshot[0],
                    snapshot[1], snapshot[2]);
        }
    }

    /**
     * 临时读数，用完删除：把本段的计数一次落定，到窗口边界时打一行。
     *
     * <p>
     * 六个值在同一把锁里加，所以任何一行都是整数段的快照：{@code certified} 加 {@code fallback} 等于段数乘每段格数，
     * {@code exact} 等于 {@code fallback} 乘八，{@code reveals} 不超过段数乘每段预算。
     */
    private static void farlands$recordSection(int certified, int fallback, long bounds, long reveals, long exact) {
        if (!FarlandsConfig.logStageMetrics) {
            return;
        }
        long[] snapshot;
        synchronized (ExPrecisionCellSampler.class) {
            SECTIONS++;
            CERTIFIED_CELLS += certified;
            FALLBACK_CELLS += fallback;
            BOUNDS_CALLS += bounds;
            REVEALS += reveals;
            EXACT_CALLS += exact;
            if (SECTIONS % REPORT_EVERY != 0L) {
                return;
            }
            snapshot = new long[] { SECTIONS, CERTIFIED_CELLS, FALLBACK_CELLS, BOUNDS_CALLS, REVEALS, EXACT_CALLS };
        }
        if (FarlandsConfig.logStageMetrics) {
            InfsFarlands.LOGGER.info(
                    "FLSIMEX secs={} certified={} fallback={} bounds={} reveals={} exact={}",
                    snapshot[0], snapshot[1], snapshot[2], snapshot[3], snapshot[4], snapshot[5]);
        }
    }

    /** 区间是否可用：两端有限且不下界大于上界。端点一坏，扩张会得到 NaN，而 NaN 在 Long2 的自然序里判在门槛之上。 */
    private static boolean farlands$ordered(Binary1280 low, Binary1280 high) {
        return low.isFinite() && high.isFinite() && low.compareTo(high) <= 0;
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
        boolean batched = false;
        if (density instanceof ExPrecisionSectionDensity provider) {
            ExPrecisionSectionSession session = provider.openExactSession(box.originX(), box.originY(), box.originZ(),
                    cellWidth, cellHeight);
            batched = session != null && session.exactRemaining(remaining);
        }
        Binary1280[] lowBounds = new Binary1280[count];
        Binary1280[] highBounds = new Binary1280[count];
        boolean[] usable = new boolean[count];
        Binary1280[] bounds = new Binary1280[2];
        for (int i = 0; i < cornersX; i++) {
            Int1024 x = box.originX().add(Int1024.of((long) i * cellWidth));
            for (int j = 0; j < cornersY; j++) {
                Int1024 y = box.originY().add(Int1024.of((long) j * cellHeight));
                for (int k = 0; k < cornersZ; k++) {
                    Int1024 z = box.originZ().add(Int1024.of((long) k * cellWidth));
                    int slot = (i * cornersY + j) * cornersZ + k;
                    Binary1280 base = batched ? remaining[slot] : density.computeRemaining(x, y, z);
                    remaining[slot] = base;
                    density.combineBounds(base, y, bounds);
                    lowBounds[slot] = bounds[0];
                    highBounds[slot] = bounds[1];
                    usable[slot] = farlands$ordered(bounds[0], bounds[1]);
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
                    Binary1280 lowest = null;
                    Binary1280 highest = null;
                    Binary1280 magnitude = Binary1280.ZERO;
                    boolean ordered = true;
                    for (int di = 0; di <= 1 && ordered; di++) {
                        for (int dj = 0; dj <= 1 && ordered; dj++) {
                            for (int dk = 0; dk <= 1; dk++) {
                                int slot = ((ic + di) * cornersY + (jc + dj)) * cornersZ + (kc + dk);
                                if (!usable[slot]) {
                                    ordered = false;
                                    break;
                                }
                                Binary1280 low = lowBounds[slot];
                                Binary1280 high = highBounds[slot];
                                if (lowest == null || low.compareTo(lowest) < 0) {
                                    lowest = low;
                                }
                                if (highest == null || high.compareTo(highest) > 0) {
                                    highest = high;
                                }
                                Binary1280 lowMagnitude = Binary1280.abs(low);
                                Binary1280 highMagnitude = Binary1280.abs(high);
                                if (lowMagnitude.compareTo(magnitude) > 0) {
                                    magnitude = lowMagnitude;
                                }
                                if (highMagnitude.compareTo(magnitude) > 0) {
                                    magnitude = highMagnitude;
                                }
                            }
                        }
                    }
                    // 角点区间本身是逐点的严格外包，但插值实现不是精确凸组合：Z 那一路按步长累加，误差能把内部值
                    // 推到门槛另一侧。所以按包络量级补一个舍入余量，两端各再挪一个 ulp。
                    // 任何一个角点的区间不可用、即非有限或端点倒置时，不做判定，直接走完整路径。
                    if (ordered) {
                        Binary1280 margin = Binary1280.scalb(magnitude, MARGIN_EXPONENT);
                        Binary1280 lower = lowest.subtract(margin).nextDown();
                        Binary1280 upper = highest.add(margin).nextUp();
                        // 判据是消费方实际看到的那一个：含水层按 value.toDouble() > 0 判，而有限数的
                        // toDouble() 为正恰好等价于 value 大于 2^-1075。拿零当门槛会把 2^-1075 量级的正
                        // 密度判成实心，而含水层判它为空。
                        boolean allPositive = lower.compareTo(POSITIVE_THRESHOLD) > 0;
                        boolean allNonPositive = upper.compareTo(POSITIVE_THRESHOLD) <= 0;
                        if ((allPositive || allNonPositive)
                                && sink.acceptCell(box.x(ic * cellWidth), box.y(jc * cellHeight),
                                        box.z(kc * cellWidth), cellWidth, cellHeight, allPositive)) {
                            continue;
                        }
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
                            widthFractions, heightFractions, inverseWidth, null);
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
            Binary1280[] heightFractions, Binary1280 inverseWidth, boolean[] decided) {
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
            for (int lx = 0; lx < cellWidth; lx++) {
                Binary1280 fx = widthFractions[lx];
                Binary1280 valueZ0 = valueXZ00.add(deltaZ0.multiply(fx));
                Binary1280 valueZ1 = valueXZ01.add(deltaZ1.multiply(fx));
                farlands$writeRow(valueZ0, valueZ1, inverseWidth, cellWidth, box, sink,
                        baseX + lx, baseY + ly, baseZ, decided);
            }
        }
    }

    private static void farlands$writeRow(Binary1280 valueZ0, Binary1280 valueZ1, Binary1280 inverseWidth,
            int cellWidth, SectionBox box, ExPrecisionSink sink, int localX, int localY, int baseZ,
            boolean[] decided) {
        int last = cellWidth - 1;
        if (decided != null) {
            int row = (localX << 8) | (localY << 4) | baseZ;
            while (last >= 0 && decided[row + last]) {
                last--;
            }
            if (last < 0) {
                return;
            }
        }
        Int1024 x = box.x(localX);
        Int1024 y = box.y(localY);
        Binary1280 step = valueZ1.subtract(valueZ0).multiply(inverseWidth);
        Binary1280 value = valueZ0;
        for (int lz = 0; lz <= last; lz++) {
            // 已决位置也要递推，否则同一行后面的精确值会变。
            if (decided == null || !decided[(localX << 8) | (localY << 4) | (baseZ + lz)]) {
                sink.accept(x, y, box.z(baseZ + lz), value);
            }
            if (lz != last) {
                value = value.add(step);
            }
        }
    }

    private static Binary1280 at(Binary1280[] corners, int i, int j, int k, int cornersY, int cornersZ) {
        return corners[(i * cornersY + j) * cornersZ + k];
    }

    private static CellFractions[] prepareCellFractions() {
        CellFractions[] out = new CellFractions[SECTION_SIZE + 1];
        for (int cell = 1; cell <= SECTION_SIZE; cell++) {
            if (SECTION_SIZE % cell == 0) {
                out[cell] = makeCellFractions(cell);
            }
        }
        return out;
    }

    private static CellFractions cellFractions(int cell) {
        if (cell > 0 && cell <= SECTION_SIZE && CELL_FRACTIONS[cell] != null) {
            return CELL_FRACTIONS[cell];
        }
        return makeCellFractions(cell);
    }

    /** 段内每个偏移量的分数：{@code offset / cell}，分母是小于等于 16 的整数。 */
    private static CellFractions makeCellFractions(int cell) {
        Binary1280 divisor = Binary1280.of((long) cell);
        Binary1280[] out = new Binary1280[cell];
        for (int offset = 0; offset < cell; offset++) {
            out[offset] = Binary1280.of((long) offset).divide(divisor);
        }
        return new CellFractions(out, Binary1280.ONE.divide(divisor));
    }
}
