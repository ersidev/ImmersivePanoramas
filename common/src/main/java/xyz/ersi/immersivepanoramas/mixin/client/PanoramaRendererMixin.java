package xyz.ersi.immersivepanoramas.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.CubeMap;
import net.minecraft.client.renderer.PanoramaRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import xyz.ersi.immersivepanoramas.client.CustomPanoramaManager;
import xyz.ersi.immersivepanoramas.client.config.ModConfig;

@Mixin(PanoramaRenderer.class)
public class PanoramaRendererMixin {

    @ModifyVariable(method = "render", at = @At("HEAD"), argsOnly = true)
    private boolean holdPanoramaSpin(boolean shouldSpin) {
        return shouldSpin && !CustomPanoramaManager.shouldHoldSpin();
    }

    @WrapOperation(
        method = "render",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/CubeMap;render(Lnet/minecraft/client/Minecraft;FF)V")
    )
    private void wrapPanoramaRender(CubeMap cubeMap, Minecraft client, float rotX, float rotY, Operation<Void> original) {
        if (!ModConfig.getInstance().isEffectivelyEnabled() || !CustomPanoramaManager.tryRender(client, rotY)) {
            original.call(cubeMap, client, rotX, rotY);
        }
    }
}
