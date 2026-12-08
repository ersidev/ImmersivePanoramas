package xyz.ersi.immersivepanoramas.client;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PanoramaCaptureTest {

    @Test
    void computePostCameraEffectMatchesCombinedCameraRollBobHurtAndBobView() {
        Vec3 camPos = new Vec3(10.0, 64.0, -30.0);
        float yaw = 137.0F;
        float pitch = -22.0F;

        Quaternionf camRot = new Quaternionf()
            .rotationYXZ((float) Math.PI - yaw * Mth.DEG_TO_RAD, -pitch * Mth.DEG_TO_RAD, 0.0F)
            .rotateZ(15.0F * Mth.DEG_TO_RAD);

        Matrix4f bobMatrix = new Matrix4f()
            .rotateZ(9.0F * Mth.DEG_TO_RAD)
            .translate(0.08F, -0.05F, 0.0F)
            .rotateZ(2.5F * Mth.DEG_TO_RAD)
            .rotateX(4.0F * Mth.DEG_TO_RAD);

        PanoramaCapture.PostCameraEffect effect =
            PanoramaCapture.computePostCameraEffect(camPos, yaw, pitch, camRot, bobMatrix);

        Vector3f worldPoint = new Vector3f(14.5F, 66.2F, -23.7F);
        Vector3f inGameView = new Vector3f(worldPoint).sub((float) camPos.x, (float) camPos.y, (float) camPos.z);
        new Quaternionf(camRot).conjugate().transform(inGameView);
        bobMatrix.transformPosition(inGameView);

        Quaternionf levelViewRot = new Quaternionf()
            .rotationYXZ((float) Math.PI - yaw * Mth.DEG_TO_RAD, -pitch * Mth.DEG_TO_RAD, 0.0F)
            .conjugate();
        Vector3f cubemapView = new Vector3f(worldPoint).sub(
            (float) effect.position().x,
            (float) effect.position().y,
            (float) effect.position().z
        );
        levelViewRot.transform(cubemapView);
        effect.tilt().transform(cubemapView);

        assertEquals(inGameView.x, cubemapView.x, 1.0E-4F);
        assertEquals(inGameView.y, cubemapView.y, 1.0E-4F);
        assertEquals(inGameView.z, cubemapView.z, 1.0E-4F);
    }
}
