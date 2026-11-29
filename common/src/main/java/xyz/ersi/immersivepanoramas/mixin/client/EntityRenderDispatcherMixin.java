package xyz.ersi.immersivepanoramas.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import xyz.ersi.immersivepanoramas.client.PanoramaCapture;

@Mixin(value = EntityRenderDispatcher.class, priority = 500)
public class EntityRenderDispatcherMixin {

    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private void skipLocalPlayerShouldRenderDuringCapture(Entity entity, Frustum frustum, double camX, double camY, double camZ,
                                                          float partialTicks, CallbackInfoReturnable<Boolean> cir) {
        if (PanoramaCapture.isCapturing() && entity == Minecraft.getInstance().player) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "submit", at = @At("HEAD"), cancellable = true)
    private void skipLocalPlayerDuringCapture(EntityRenderState state, CameraRenderState camera, double x, double y, double z,
                                              PoseStack pose, SubmitNodeCollector collector, CallbackInfo ci) {
        if (PanoramaCapture.isCapturing() && state instanceof AvatarRenderState avatar) {
            LocalPlayer player = Minecraft.getInstance().player;
            if (player != null && avatar.id == player.getId()) {
                ci.cancel();
            }
        }
    }
}
