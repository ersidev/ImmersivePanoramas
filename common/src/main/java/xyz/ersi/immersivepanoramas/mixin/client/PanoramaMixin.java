package xyz.ersi.immersivepanoramas.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.renderer.Panorama;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import xyz.ersi.immersivepanoramas.client.CustomPanoramaManager;

@Mixin(Panorama.class)
public class PanoramaMixin {

    @ModifyExpressionValue(
        method = "extractRenderState",
        at = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/Panorama;shouldSpin:Z")
    )
    private boolean holdPanoramaSpin(boolean shouldSpin) {
        return shouldSpin && !CustomPanoramaManager.shouldHoldSpin();
    }
}
