package xyz.ersi.immersivepanoramas.mixin.client;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import xyz.ersi.immersivepanoramas.client.PanoramaCapture;
import xyz.ersi.immersivepanoramas.client.config.ModConfig;

@Mixin(value = Camera.class, priority = 2000)
public abstract class CameraMixin {
    @Shadow @Final private static Vector3f FORWARDS;
    @Shadow @Final private static Vector3f UP;
    @Shadow @Final private static Vector3f LEFT;

    @Shadow @Final private BlockPos.MutableBlockPos blockPosition;
    @Shadow @Final private Vector3f forwards;
    @Shadow @Final private Vector3f up;
    @Shadow @Final private Vector3f left;
    @Shadow @Final private Quaternionf rotation;

    @Shadow private Vec3 position;
    @Shadow private float xRot;
    @Shadow private float yRot;
    @Shadow private boolean initialized;
    @Shadow private boolean detached;

    // enforce exact position and zero-roll orientation after all camera mods run
    @Inject(method = "setup", at = @At("TAIL"))
    private void applyCaptureView(BlockGetter level, Entity entity, boolean detached, boolean thirdPersonReverse,
                                  float partialTick, CallbackInfo ci) {
        Camera camera = (Camera) (Object) this;
        Minecraft client = Minecraft.getInstance();
        PanoramaCapture.CameraView view = PanoramaCapture.getCaptureView(camera);
        if (view == null) {
            if (this.initialized && !ModConfig.isDisabledByConflict()
                && !client.gameRenderer.isPanoramicMode() && camera == client.gameRenderer.getMainCamera()) {
                float fov = (float) ((GameRendererAccessor) client.gameRenderer).captureFov(camera, partialTick, true);
                PanoramaCapture.recordLiveCamera(client.level, this.position, this.yRot, this.xRot, fov, this.rotation);
            }
            return;
        }

        if (view.position() != null) {
            this.position = view.position();
            this.blockPosition.set(this.position.x, this.position.y, this.position.z);
        }

        this.yRot = view.yaw();
        this.xRot = view.pitch();
        this.rotation.rotationYXZ(
            (float) Math.PI - this.yRot * (float) (Math.PI / 180.0),
            -this.xRot * (float) (Math.PI / 180.0),
            0.0F
        );
        FORWARDS.rotate(this.rotation, this.forwards);
        UP.rotate(this.rotation, this.up);
        LEFT.rotate(this.rotation, this.left);
        this.detached = false;
    }
}
