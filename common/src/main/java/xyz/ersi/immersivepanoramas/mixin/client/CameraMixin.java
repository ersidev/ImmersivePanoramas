package xyz.ersi.immersivepanoramas.mixin.client;

import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Projection;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;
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
    @Shadow @Final private static Vector3fc FORWARDS;
    @Shadow @Final private static Vector3fc UP;
    @Shadow @Final private static Vector3fc LEFT;

    @Shadow @Final private Minecraft minecraft;
    @Shadow @Final private BlockPos.MutableBlockPos blockPosition;
    @Shadow @Final private Vector3f forwards;
    @Shadow @Final private Vector3f up;
    @Shadow @Final private Vector3f left;
    @Shadow @Final private Quaternionf rotation;
    @Shadow @Final private Projection projection;
    @Shadow @Final private Matrix4f cachedViewRotMatrix;

    @Shadow private Vec3 position;
    @Shadow private float xRot;
    @Shadow private float yRot;
    @Shadow private boolean initialized;
    @Shadow private boolean isPanoramicMode;
    @Shadow private boolean detached;
    @Shadow private float fov;
    @Shadow private float depthFar;
    @Shadow private int matrixPropertiesDirty;
    @Shadow private Frustum cullFrustum;

    @Shadow public abstract Matrix4f getViewRotationMatrix(Matrix4f dest);
    @Shadow private Matrix4f createProjectionMatrixForCulling() { throw new AssertionError(); }
    @Shadow private void prepareCullFrustum(Matrix4fc modelViewMatrix, Matrix4f projectionMatrixForCulling, Vec3 cameraPos) {}
    @Shadow private void setupPerspective(float zNear, float zFar, float fov, float width, float height) {}

    // enforce exact position, zero-roll orientation, FOV, frustum, and perspective after all camera mods run
    @Inject(method = "update", at = @At("TAIL"))
    private void applyCaptureView(DeltaTracker deltaTracker, CallbackInfo ci) {
        Camera camera = (Camera) (Object) this;
        PanoramaCapture.CameraView view = PanoramaCapture.getCaptureView(camera);
        if (view == null) {
            if (this.initialized && !this.isPanoramicMode && !ModConfig.isDisabledByConflict()
                && camera == this.minecraft.gameRenderer.mainCamera()) {
                PanoramaCapture.recordLiveCamera(this.minecraft.level, this.position, this.yRot, this.xRot, this.fov, this.rotation);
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
        this.matrixPropertiesDirty |= 3;
        this.detached = false;
        this.fov = view.fov();

        this.prepareCullFrustum(this.getViewRotationMatrix(this.cachedViewRotMatrix), this.createProjectionMatrixForCulling(), this.position);
        float windowWidth = this.minecraft.getWindow().getWidth();
        float windowHeight = this.minecraft.getWindow().getHeight();
        this.setupPerspective(Camera.PROJECTION_Z_NEAR, this.depthFar, this.fov, windowWidth, windowHeight);
    }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void enforceCleanCaptureState(CameraRenderState cameraState, DeltaTracker deltaTracker, CallbackInfo ci) {
        Camera camera = (Camera) (Object) this;
        PanoramaCapture.CameraView view = PanoramaCapture.getCaptureView(camera);
        if (view == null) {
            return;
        }

        cameraState.isPanoramicMode = true;
        cameraState.isFirstPerson = true;
        cameraState.pos = this.position;
        cameraState.xRot = this.xRot;
        cameraState.yRot = this.yRot;
        cameraState.blockPos = this.blockPosition;
        cameraState.orientation.set(this.rotation);
        cameraState.cullFrustum.set(this.cullFrustum);
        this.projection.getMatrix(cameraState.projectionMatrix);
        this.getViewRotationMatrix(cameraState.viewRotationMatrix);
        cameraState.entityRenderState.isDeadOrDying = false;
        cameraState.entityRenderState.hurtTime = 0.0F;
        cameraState.entityRenderState.deathTime = 0.0F;
        cameraState.entityRenderState.bob = 0.0F;
    }
}
