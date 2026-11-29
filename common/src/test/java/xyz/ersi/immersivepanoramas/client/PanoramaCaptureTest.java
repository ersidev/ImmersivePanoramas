package xyz.ersi.immersivepanoramas.client;

import net.minecraft.client.DeltaTracker;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PanoramaCaptureTest {

    @Test
    void faceToLayerIsExactBijectionMatchingMinecraftCubemapOrder() {
        int[] expected = {4, 0, 5, 1, 3, 2};
        Set<Integer> layers = new HashSet<>();
        for (int face = 0; face < PanoramaCapture.FACE_COUNT; face++) {
            int layer = CustomCubeMapTexture.faceToLayer(face);
            assertEquals(expected[face], layer);
            assertTrue(layers.add(layer), "Duplicate cubemap layer for face " + face);
        }
        assertEquals(PanoramaCapture.FACE_COUNT, layers.size());
    }

    @Test
    void chooseFaceSizeClampsAndStepsTo64Pixels() {
        int small = PanoramaCapture.chooseFaceSize(480, 90.0F);
        assertEquals(1024, small);

        int large = PanoramaCapture.chooseFaceSize(2160, 70.0F);
        assertEquals(1536, large);

        int mid = PanoramaCapture.chooseFaceSize(720, 85.0F);
        assertEquals(0, mid % 64);
        assertTrue(mid >= 1024 && mid <= 1536);

        // invalid FOV falls back cleanly to 85°
        assertEquals(PanoramaCapture.chooseFaceSize(720, 85.0F), PanoramaCapture.chooseFaceSize(720, 0.0F));
        assertEquals(PanoramaCapture.chooseFaceSize(720, 85.0F), PanoramaCapture.chooseFaceSize(720, -10.0F));
        assertEquals(PanoramaCapture.chooseFaceSize(720, 85.0F), PanoramaCapture.chooseFaceSize(720, 180.0F));
        assertEquals(PanoramaCapture.chooseFaceSize(720, 85.0F), PanoramaCapture.chooseFaceSize(720, Float.NaN));
        assertEquals(PanoramaCapture.chooseFaceSize(720, 85.0F), PanoramaCapture.chooseFaceSize(720, Float.POSITIVE_INFINITY));
    }

    @Test
    void freezeDeltaTrackerPreservesPartialTicksWithZeroDelta() {
        float[] partialTicks = {0.25F, 0.75F};
        DeltaTracker source = new DeltaTracker() {
            @Override
            public float getGameTimeDeltaTicks() {
                return 1.5F;
            }

            @Override
            public float getGameTimeDeltaPartialTick(boolean ignoreFreeze) {
                return ignoreFreeze ? partialTicks[1] : partialTicks[0];
            }

            @Override
            public float getRealtimeDeltaTicks() {
                return 2.0F;
            }
        };

        DeltaTracker frozen = PanoramaCapture.freezeDeltaTracker(source);
        partialTicks[0] = 0.9F;
        partialTicks[1] = 0.95F;

        assertEquals(0.0F, frozen.getGameTimeDeltaTicks());
        assertEquals(0.0F, frozen.getRealtimeDeltaTicks());
        assertEquals(0.25F, frozen.getGameTimeDeltaPartialTick(false));
        assertEquals(0.75F, frozen.getGameTimeDeltaPartialTick(true));
    }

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
