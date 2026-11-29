package xyz.ersi.immersivepanoramas.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.client.renderer.state.OptionsRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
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
    private GameRenderState gameRenderState;

    @Shadow
    @Final
    private RenderTarget mainRenderTarget;

    @Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;applyPostEffects()V", shift = At.Shift.AFTER))
    private void grabCapturedWorldFrame(CallbackInfo ci) {
        if (PanoramaCapture.isCapturing()) {
            PanoramaCapture.onWorldFrameRendered(this.mainRenderTarget);
        }
    }

    @WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;render()V"))
    private void skipGuiRenderDuringCapture(GuiRenderer guiRenderer, Operation<Void> original) {
        if (!PanoramaCapture.isCapturing()) {
            original.call(guiRenderer);
        }
    }

    @WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;tryTakeScreenshotIfNeeded()V"))
    private void skipAutoScreenshotDuringCapture(GameRenderer instance, Operation<Void> original) {
        if (!PanoramaCapture.isCapturing()) {
            original.call(instance);
        }
    }

    @WrapOperation(method = "extract", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Gui;extractRenderState(Lnet/minecraft/client/DeltaTracker;ZZ)V"))
    private void skipGuiExtractionDuringCapture(Gui gui, DeltaTracker deltaTracker, boolean shouldRenderLevel,
                                                boolean resourcesLoaded, Operation<Void> original) {
        if (PanoramaCapture.isCapturing()) {
            this.gameRenderState.guiRenderState.reset();
            return;
        }
        original.call(gui, deltaTracker, shouldRenderLevel, resourcesLoaded);
    }

    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void clearSpinningEffectsDuringCapture(CallbackInfo ci) {
        if (PanoramaCapture.isCapturing()) {
            PlayerRenderState playerState = this.gameRenderState.levelRenderState.playerRenderState;
            playerState.portalEffectIntensity = 0.0F;
            playerState.nauseaEffectIntensity = 0.0F;
        }
    }

    @WrapMethod(method = {"bobHurt", "bobView"})
    private void skipCameraBobDuringCapture(CameraRenderState cameraState, PoseStack poseStack, Operation<Void> original) {
        if (!PanoramaCapture.isCapturing()) {
            original.call(cameraState, poseStack);
        }
    }

    @WrapMethod(method = "render3dHud")
    private void skip3dHudDuringCapture(CameraRenderState cameraState, PlayerRenderState playerState,
                                        OptionsRenderState optionsState, boolean consistentDepthRequired,
                                        Operation<Void> original) {
        if (!PanoramaCapture.isCapturing()) {
            original.call(cameraState, playerState, optionsState, consistentDepthRequired);
        }
    }
}
