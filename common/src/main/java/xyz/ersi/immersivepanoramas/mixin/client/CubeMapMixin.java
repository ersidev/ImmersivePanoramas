package xyz.ersi.immersivepanoramas.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.CubeMap;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import xyz.ersi.immersivepanoramas.client.CustomPanoramaManager;

@Mixin(CubeMap.class)
public class CubeMapMixin {
    @ModifyArg(
        method = "render",
        at = @At(value = "INVOKE", target = "Lorg/joml/Matrix4f;setPerspective(FFFF)Lorg/joml/Matrix4f;", remap = false),
        index = 0
    )
    private float matchFrozenWorldFov(float fov) {
        return (float) Math.toRadians(CustomPanoramaManager.getPanoramaFov((CubeMap) (Object) this, (float) Math.toDegrees(fov)));
    }

    @WrapOperation(
        method = "render",
        at = @At(value = "INVOKE", target = "Lorg/joml/Matrix4fStack;rotationX(F)Lorg/joml/Matrix4f;", remap = false)
    )
    private Matrix4f applySavedCameraTilt(Matrix4fStack stack, float angle, Operation<Matrix4f> original) {
        Quaternionf tilt = CustomPanoramaManager.getPanoramaTilt((CubeMap) (Object) this);
        if (tilt != null) {
            return stack.rotation(tilt).rotateX(angle);
        }
        return original.call(stack, angle);
    }
}
