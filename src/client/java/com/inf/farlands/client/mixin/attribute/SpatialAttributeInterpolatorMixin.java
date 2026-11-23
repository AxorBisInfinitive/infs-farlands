package com.inf.farlands.client.mixin.attribute;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.inf.farlands.simulation.model.SimulationConfig;

import net.minecraft.util.ARGB;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeMap;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.attribute.SpatialAttributeInterpolator;
import net.minecraft.world.phys.Vec3;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 天空色的混合改成 1.21.x 的算式：逐个样本乘权重累加，再除以累加权重。
 *
 * <p>
 * 26.1.2 的 {@code applyAttributeLayer} 先把样本按属性表去重，只剩一个来源时直接返回该来源的值，一次除法都不做。
 * 1.21.x 的 {@code CubicSampler.gaussianSampleVec3} 相反：分子与分母各自累加，最后一次
 * {@code scale(1.0 / g)}。极端坐标上每轴权重到 {@code rel} 量级，216 项的累加把权重和的真值 4096 埋进舍入噪声，
 * 分母会落成 0 或换号，颜色随之损坏并频闪。
 *
 * <p>
 * 本条只换混合的算术，不换样本来源、层序与时间线：返回值仍是群系那一层的值，维度常量层、时间线、天气、闪电与
 * {@code sanitizeValue} 都在上游照常叠。所以它改不出「昼夜不再影响天空」这类语义漂移。
 *
 * <p>
 * 为什么不改现有的单来源短路：把一个来源自己除以自己的权重和，得到的是该来源的值本身，同源相除不产生噪声。
 * 为什么不换整条取值链：那要自己复刻层序，等于把属性系统重写一遍。
 *
 * <p>
 * 登记在客户端配置，所以专用服务器不应用它。目标类是 common 侧类，客户端配置混 common 类在本仓库有先例，
 * {@code debug.tool.clamp.EntityPickMixin} 混的就是 {@code Entity}。
 */
@Mixin(SpatialAttributeInterpolator.class)
public abstract class SpatialAttributeInterpolatorMixin {

    /**
     * 一 tick 的样本数：{@code GaussianSampler} 的 6 乘 6 乘 6。只作初始容量，采样数变大时数组自己翻倍。
     */
    @Unique
    private static final int CAPACITY = 216;

    /** 本 tick 的样本属性表，按 {@code accumulate} 的调用顺序。懒建，见仓库既有的无初始化器约定。 */
    @Unique
    private List<EnvironmentAttributeMap> farlands$samples;

    /** 与 {@link #farlands$samples} 一一对应的权重。 */
    @Unique
    private double[] farlands$weights;

    /** 本 tick 已记录的样本数。 */
    @Unique
    private int farlands$count;

    /**
     * 记一个样本。{@code accumulate} 原有的合并照跑，本条只旁路留一份原始序列。
     *
     * <p>回调类型由目标方法的返回类型决定，不由「要不要改返回值」决定：{@code accumulate} 返回自身，所以必须收
     * {@code CallbackInfoReturnable}，尽管处理体不碰它。
     */
    @Inject(method = "accumulate", at = @At("TAIL"))
    private void farlands$recordSample(double weight, EnvironmentAttributeMap attributes,
            CallbackInfoReturnable<SpatialAttributeInterpolator> cir) {
        if (this.farlands$weights == null) {
            this.farlands$weights = new double[CAPACITY];
            this.farlands$samples = new ArrayList<>(CAPACITY);
        }
        if (this.farlands$count == this.farlands$weights.length) {
            this.farlands$weights = Arrays.copyOf(this.farlands$weights, this.farlands$weights.length * 2);
        }
        if (this.farlands$count < this.farlands$samples.size()) {
            this.farlands$samples.set(this.farlands$count, attributes);
        } else {
            this.farlands$samples.add(attributes);
        }
        this.farlands$weights[this.farlands$count] = weight;
        this.farlands$count++;
    }

    /**
     * 清样本计数，数组留着复用。
     *
     * <p>缓存本身仍是原类的那张表，由原 {@code clear} 清。
     */
    @Inject(method = "clear", at = @At("TAIL"))
    private void farlands$clearSamples(CallbackInfo ci) {
        this.farlands$count = 0;
    }

    /**
     * 按 1.21.x 的算式重算天空色并覆盖返回值。
     *
     * <p>
     * 覆盖发生在返回处，所以三个 return 都经过这里：单来源短路那一支正是要去掉的，空表那一支由样本计数挡住。
     *
     * <p>
     * 通道换算与 1.21.x 的 {@code Vec3.fromRGB24} 逐句对应，{@code weightSum} 的累加位置与
     * {@code CubicSampler} 一致，分子分母各自独立累加，最后除一次。这个除法就是本条要请回来的东西。
     *
     * <p>
     * 只在开关开、属性是天空色、有样本、基值是整数时替换，其余一律透传。
     */
    @Inject(method = "applyAttributeLayer", at = @At("RETURN"), cancellable = true)
    private void farlands$divideBack(EnvironmentAttribute<?> attribute, Object baseValue,
            CallbackInfoReturnable<Object> cir) {
        if (!SimulationConfig.enableSkyFlicker || attribute != EnvironmentAttributes.SKY_COLOR) {
            return;
        }
        int count = this.farlands$count;
        // 第一帧的 getValue 可能早于第一次 tick，那时还没有样本。
        if (count == 0 || !(baseValue instanceof Integer base)) {
            return;
        }
        double weightSum = 0.0;
        double redSum = 0.0;
        double greenSum = 0.0;
        double blueSum = 0.0;
        for (int i = 0; i < count; i++) {
            int color = this.farlands$samples.get(i).applyModifier(EnvironmentAttributes.SKY_COLOR, base);
            double weight = this.farlands$weights[i];
            weightSum += weight;
            redSum += (color >> 16 & 0xFF) / 255.0 * weight;
            greenSum += (color >> 8 & 0xFF) / 255.0 * weight;
            blueSum += (color & 0xFF) / 255.0 * weight;
        }
        cir.setReturnValue(ARGB.color(new Vec3(redSum / weightSum, greenSum / weightSum, blueSum / weightSum)));
    }
}
