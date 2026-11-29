package xyz.ersi.immersivepanoramas.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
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

    @WrapWithCondition(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;pauseGame(Z)V"))
    private boolean skipPauseDuringCapture(Minecraft instance, boolean pauseOnly) {
        return !PanoramaCapture.isCapturing();
    }

    @WrapWithCondition(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;tryTakeScreenshotIfNeeded()V"))
    private boolean skipAutoScreenshotDuringCapture(GameRenderer instance) {
        return !PanoramaCapture.isCapturing();
    }

    @Inject(method = "render", at = @At(value = "INVOKE", ordinal = 0, target = "Lcom/mojang/blaze3d/systems/RenderSystem;clear(IZ)V", remap = false), cancellable = true)
    private void grabCapturedWorldFrameAndSkipGui(CallbackInfo ci) {
        if (PanoramaCapture.isCapturing()) {
            PanoramaCapture.onWorldFrameRendered(this.minecraft.getMainRenderTarget());
            this.minecraft.getProfiler().pop();
            ci.cancel();
        }
    }

    @WrapMethod(method = "getFov")
    private double keepCaptureFov(Camera camera, float partialTick, boolean useConfiguredFov, Operation<Double> original) {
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
    private void skipHandDuringCapture(Camera camera, float partialTick, Matrix4f projectionMatrix, Operation<Void> original) {
        if (!PanoramaCapture.isCapturing()) {
            original.call(camera, partialTick, projectionMatrix);
        }
    }
}
