package xyz.ersi.immersivepanoramas.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.LevelReader;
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
                                                          CallbackInfoReturnable<Boolean> cir) {
        if (PanoramaCapture.isCapturing() && entity == Minecraft.getInstance().player) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void skipLocalPlayerDuringCapture(Entity entity, double x, double y, double z, float yaw,
                                              float partialTicks, PoseStack pose, MultiBufferSource buffers,
                                              int light, CallbackInfo ci) {
        if (PanoramaCapture.isCapturing() && entity == Minecraft.getInstance().player) {
            ci.cancel();
        }
    }

    @Inject(method = "renderShadow", at = @At("HEAD"), cancellable = true)
    private static void hideLocalPlayerShadowDuringCapture(PoseStack pose, MultiBufferSource buffers, Entity entity,
                                                           float strength, float partialTicks, LevelReader level,
                                                           float radius, CallbackInfo ci) {
        if (PanoramaCapture.isCapturing() && entity == Minecraft.getInstance().player) {
            ci.cancel();
        }
    }
}
