package xyz.ersi.immersivepanoramas.mixin.client;

import net.minecraft.client.renderer.Panorama;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import xyz.ersi.immersivepanoramas.client.CustomPanoramaManager;

@Mixin(Panorama.class)
public class PanoramaMixin {

    @ModifyVariable(method = "extractRenderState", at = @At("HEAD"), argsOnly = true)
    private boolean holdPanoramaSpin(boolean shouldSpin) {
        return shouldSpin && !CustomPanoramaManager.shouldHoldSpin();
    }
}
