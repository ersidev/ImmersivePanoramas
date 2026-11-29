package xyz.ersi.immersivepanoramas.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4fc;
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
    private GameRenderState gameRenderState;

    @Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/fog/FogRenderer;endFrame()V"))
    private void grabCapturedWorldFrame(CallbackInfo ci) {
        if (PanoramaCapture.isCapturing()) {
            PanoramaCapture.onWorldFrameRendered(this.minecraft.getMainRenderTarget());
        }
    }

    @WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V"))
    private void skipGuiRenderDuringCapture(GuiRenderer guiRenderer, GpuBufferSlice fogBuffer, Operation<Void> original) {
        if (!PanoramaCapture.isCapturing()) {
            original.call(guiRenderer, fogBuffer);
        }
    }

    @WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;tryTakeScreenshotIfNeeded()V"))
    private void skipAutoScreenshotDuringCapture(GameRenderer instance, Operation<Void> original) {
        if (!PanoramaCapture.isCapturing()) {
            original.call(instance);
        }
    }

    @WrapOperation(method = "extract", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;extractGui(Lnet/minecraft/client/DeltaTracker;ZZ)V"))
    private void skipGuiExtractionDuringCapture(GameRenderer instance, DeltaTracker deltaTracker, boolean shouldRenderLevel,
                                                boolean resourcesLoaded, Operation<Void> original) {
        if (PanoramaCapture.isCapturing()) {
            this.gameRenderState.guiRenderState.reset();
            return;
        }
        original.call(instance, deltaTracker, shouldRenderLevel, resourcesLoaded);
    }

    @ModifyExpressionValue(method = "renderLevel", at = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/state/OptionsRenderState;screenEffectScale:F"))
    private float clearSpinningEffectsDuringCapture(float scale) {
        return PanoramaCapture.isCapturing() ? 0.0F : scale;
    }

    @WrapMethod(method = {"bobHurt", "bobView"})
    private void skipCameraBobDuringCapture(CameraRenderState cameraState, PoseStack poseStack, Operation<Void> original) {
        if (!PanoramaCapture.isCapturing()) {
            original.call(cameraState, poseStack);
        }
    }

    @WrapMethod(method = "renderItemInHand")
    private void skipHandDuringCapture(CameraRenderState cameraState, float partialTick, Matrix4fc viewMatrix, Operation<Void> original) {
        if (!PanoramaCapture.isCapturing()) {
            original.call(cameraState, partialTick, viewMatrix);
        }
    }

    @WrapWithCondition(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/ScreenEffectRenderer;renderScreenEffect(ZZFLnet/minecraft/client/renderer/SubmitNodeCollector;Z)V"))
    private boolean skipScreenEffectDuringCapture(ScreenEffectRenderer renderer, boolean isFirstPerson, boolean sleeping,
                                                  float partialTick, SubmitNodeCollector collector, boolean isHudHidden) {
        return !PanoramaCapture.isCapturing();
    }

    @WrapWithCondition(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/DebugScreenOverlay;render3dCrosshair(Lnet/minecraft/client/renderer/state/level/CameraRenderState;I)V"))
    private boolean skipDebugCrosshairDuringCapture(DebugScreenOverlay overlay, CameraRenderState cameraState, int guiScale) {
        return !PanoramaCapture.isCapturing();
    }
}
