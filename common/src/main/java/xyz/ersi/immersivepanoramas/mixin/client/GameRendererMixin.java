package xyz.ersi.immersivepanoramas.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.resource.CrossFrameResourcePool;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import xyz.ersi.immersivepanoramas.client.PanoramaCapture;

@Mixin(value = GameRenderer.class, priority = 2000)
public class GameRendererMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    @Final
    private SubmitNodeStorage submitNodeStorage;

    @Shadow
    @Final
    private FeatureRenderDispatcher featureRenderDispatcher;

    @Shadow
    @Final
    private CrossFrameResourcePool resourcePool;

    @WrapWithCondition(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;pauseGame(Z)V"))
    private boolean skipPauseDuringCapture(Minecraft instance, boolean pauseOnly) {
        return !PanoramaCapture.isCapturing();
    }

    @WrapWithCondition(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;tryTakeScreenshotIfNeeded()V"))
    private boolean skipAutoScreenshotDuringCapture(GameRenderer instance) {
        return !PanoramaCapture.isCapturing();
    }

    @Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/fog/FogRenderer;endFrame()V", shift = At.Shift.AFTER), cancellable = true)
    private void grabCapturedWorldFrameAndSkipGui(CallbackInfo ci) {
        if (PanoramaCapture.isCapturing()) {
            PanoramaCapture.onWorldFrameRendered(this.minecraft.getMainRenderTarget());
            this.submitNodeStorage.endFrame();
            this.featureRenderDispatcher.endFrame();
            this.resourcePool.endFrame();
            ci.cancel();
        }
    }

    @WrapMethod(method = "getFov")
    private float keepCaptureFov(Camera camera, float partialTick, boolean useConfiguredFov, Operation<Float> original) {
        PanoramaCapture.CameraView view = PanoramaCapture.getCaptureView(camera);
        if (view != null && useConfiguredFov) {
            return view.fov();
        }
        return original.call(camera, partialTick, useConfiguredFov);
    }

    @ModifyExpressionValue(method = "renderLevel", at = @At(value = "INVOKE", target = "Ljava/lang/Double;floatValue()F"))
    private float clearSpinningEffectsDuringCapture(float scale) {
        return PanoramaCapture.isCapturing() ? 0.0F : scale;
    }

    @WrapMethod(method = {"bobHurt", "bobView"})
    private void skipCameraBobDuringCapture(PoseStack poseStack, float partialTick, Operation<Void> original) {
        if (!PanoramaCapture.isCapturing()) {
            original.call(poseStack, partialTick);
        }
    }

    @WrapMethod(method = "renderItemInHand")
    private void skipHandDuringCapture(float partialTick, boolean sleeping, Matrix4f projectionMatrix, Operation<Void> original) {
        if (!PanoramaCapture.isCapturing()) {
            original.call(partialTick, sleeping, projectionMatrix);
        }
    }

    @WrapWithCondition(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/ScreenEffectRenderer;renderScreenEffect(ZFLnet/minecraft/client/renderer/SubmitNodeCollector;)V"))
    private boolean skipScreenEffectDuringCapture(ScreenEffectRenderer renderer, boolean isFirstPerson,
                                                  float partialTick, SubmitNodeCollector collector) {
        return !PanoramaCapture.isCapturing();
    }

    @WrapWithCondition(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/DebugScreenOverlay;render3dCrosshair(Lnet/minecraft/client/Camera;)V"))
    private boolean skipDebugCrosshairDuringCapture(DebugScreenOverlay overlay, Camera camera) {
        return !PanoramaCapture.isCapturing();
    }
}
