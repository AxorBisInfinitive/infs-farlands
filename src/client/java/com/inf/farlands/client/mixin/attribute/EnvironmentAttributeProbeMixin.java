package com.inf.farlands.client.mixin.attribute;

import java.util.Map;

import com.inf.farlands.simulation.model.SimulationConfig;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeProbe;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.attribute.GaussianSampler;
import net.minecraft.world.attribute.SpatialAttributeInterpolator;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 群系取色改成按帧：每帧用当帧相机位置重采样本，并丢掉 tick 缓存。
 *
 * <p>
 * 原实现每 tick 在 {@code tick} 里用 tick 时刻的位置采一次 216 个样本，帧内靠 {@code ValueProbe} 的
 * {@code partialTickLerp} 在两个 tick 的值之间插值。于是颜色以 tick 为粒度变化，帧内只是被抹平。本类把采样挪到
 * 取值的头部：位置取当帧相机位置，采完把那个探针从表里摘掉，原体的 {@code computeIfAbsent} 会新建一个，新探针的
 * {@code lastValue} 与 {@code newValue} 同值，随后的插值因此退化成恒等，颜色逐帧更新。
 *
 * <p>
 * 只管节奏，不管算式。混合时做不做除法由 {@code SpatialAttributeInterpolatorMixin} 与
 * {@code enableSkyFlicker} 决定；本条由 {@code enablePerFrameBiomeColor} 决定。两个开关正交：关掉按帧之后，
 * 除法仍在，只是样本停在 tick 粒度。
 *
 * <p>
 * 判据只对天空色取用，但样本存在所有空间插值属性共用的那张插值器上，所以同帧后续取值拿到的也是按帧样本。雾色、
 * 云色、水下雾色因此跟着变节奏。这一条写在配置条目的注释里。
 *
 * <p>
 * 为什么读 {@code Minecraft} 的相机而不是 {@code this.position}：{@code this.position} 只在 {@code Camera.tick}
 * 里更新，是 tick 时刻的值；当帧位置在 {@code Camera.update} 的 {@code alignWithEntity} 里写，抽取阶段它在
 * {@code this.position} 之外另有一份，只有相机实例拿得到。
 */
@Mixin(EnvironmentAttributeProbe.class)
public abstract class EnvironmentAttributeProbeMixin {

    /** 样本所在的插值器，本类要在取值头部重建它。 */
    @Shadow
    @Final
    private SpatialAttributeInterpolator biomeInterpolator;

    /** 每属性一个的取值探针。摘掉一条即让它的 tick 缓存与插值一起作废。 */
    @Shadow
    @Final
    private Map<EnvironmentAttribute<?>, ?> valueProbes;

    /** 原实现拍的粒度是 tick，本类要读它与群系管理器。 */
    @Shadow
    private Level level;

    /** 上一次重采时用的相机位置，用来判「这一帧采过了没有」。 */
    @Unique
    private Vec3 farlands$samplePos;

    /** 样本是否已是当帧的。{@code tick} 用 tick 位置重采过就置假。 */
    @Unique
    private boolean farlands$fresh;

    /**
     * tick 重采过样本，标记作废。
     *
     * <p>下一个取值必重采，不会用到 tick 位置的样本。
     */
    @Inject(method = "tick", at = @At("TAIL"))
    private void farlands$markStale(Level level, Vec3 position, CallbackInfo ci) {
        this.farlands$fresh = false;
    }

    /**
     * 按帧重采样本并丢掉缓存。只在开关开、属性是天空色、关卡已装时做。
     *
     * <p>
     * 顺序是契约：先重采再摘缓存。反过来的话，原体的 {@code computeIfAbsent} 会拿旧样本算一次值，那一帧就白过了。
     *
     * <p>
     * 同一帧的第二次取值位置不变，直接返回，既不重采也不摘缓存，命中第一次建的探针。
     */
    @Inject(method = "getValue", at = @At("HEAD"))
    private void farlands$refreshPerFrame(EnvironmentAttribute<?> attribute, float partialTicks,
            CallbackInfoReturnable<Object> cir) {
        if (!SimulationConfig.enablePerFrameBiomeColor || attribute != EnvironmentAttributes.SKY_COLOR
                || this.level == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.gameRenderer == null) {
            return;
        }
        Camera camera = minecraft.gameRenderer.getMainCamera();
        if (camera == null) {
            return;
        }
        Vec3 frame = camera.position();
        if (this.farlands$fresh && frame.equals(this.farlands$samplePos)) {
            return;
        }
        this.farlands$samplePos = frame;
        this.farlands$fresh = true;
        this.biomeInterpolator.clear();
        // 与 tick 那一份同一个采样中心与同一套核：sample 内部先减 0.5，所以这里传 pos * 0.25。
        GaussianSampler.sample(frame.scale(0.25), this.level.getBiomeManager()::getNoiseBiomeAtQuart,
                (weight, biome) -> this.biomeInterpolator.accumulate(weight, biome.value().getAttributes()));
        this.valueProbes.remove(attribute);
    }
}
