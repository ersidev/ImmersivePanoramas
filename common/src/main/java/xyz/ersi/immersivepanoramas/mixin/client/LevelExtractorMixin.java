package xyz.ersi.immersivepanoramas.mixin.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import xyz.ersi.immersivepanoramas.client.PanoramaCapture;

@Mixin(LevelExtractor.class)
public class LevelExtractorMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "isEntityVisible", at = @At("HEAD"), cancellable = true)
    private void hideLocalPlayerDuringCapture(Entity entity, Frustum frustum, double camX, double camY, double camZ,
                                              float partialTicks, long chunkFadeDuration, CallbackInfoReturnable<Boolean> cir) {
        if (PanoramaCapture.isCapturing() && entity == this.minecraft.player) {
            cir.setReturnValue(false);
        }
    }
}
