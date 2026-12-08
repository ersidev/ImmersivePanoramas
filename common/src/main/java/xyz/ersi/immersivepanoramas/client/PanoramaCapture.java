package xyz.ersi.immersivepanoramas.client;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuFence;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.Panorama;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;
import xyz.ersi.immersivepanoramas.client.CustomPanoramaManager.CapturedView;
import xyz.ersi.immersivepanoramas.client.config.ModConfig;
import xyz.ersi.immersivepanoramas.client.config.ModConfig.CaptureResolution;
import xyz.ersi.immersivepanoramas.mixin.client.GameRendererAccessor;
import xyz.ersi.immersivepanoramas.mixin.client.PanoramaAccessor;

import java.nio.ByteBuffer;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public class PanoramaCapture {
    private static final int FACE_SIZE_STEP = 64;
    static final int FACE_COUNT = 6;
    private static final long READBACK_TIMEOUT = TimeUnit.SECONDS.toNanos(10);
    private static final Runnable NO_OP = () -> {};

    private static boolean isCapturing;
    private static CameraView captureView;
    private static Consumer<RenderTarget> activeFrameGrabber;
    private static PendingCapture pendingCapture;
    private static ClientLevel lastCameraLevel;
    private static Vec3 lastCameraPos;
    private static float lastCameraYaw;
    private static float lastCameraPitch;
    private static float lastCameraFov;
    private static Quaternionf lastCameraRotation;

    public static boolean isCapturing() {
        return isCapturing;
    }

    public static void recordLiveCamera(
        ClientLevel level,
        Vec3 position,
        float yaw,
        float pitch,
        float fov,
        Quaternionfc rotation
    ) {
        lastCameraLevel = level;
        lastCameraPos = position;
        lastCameraYaw = yaw;
        lastCameraPitch = pitch;
        lastCameraFov = fov;
        lastCameraRotation = rotation != null ? new Quaternionf(rotation) : null;
    }

    public static void clearLiveCamera() {
        lastCameraLevel = null;
        lastCameraPos = null;
        lastCameraRotation = null;
    }

    public static boolean captureOnDisconnect(Minecraft client) {
        LocalPlayer player = client.player;
        ModConfig config = ModConfig.getInstance();
        if (client.level == null || player == null || isCapturing || !config.isAllowed(client)) {
            return false;
        }

        boolean hasRecorded = lastCameraLevel == client.level && lastCameraPos != null;
        Camera camera = client.gameRenderer.getMainCamera();
        boolean hasCamera = !hasRecorded && camera.isInitialized() && !camera.isPanoramicMode();
        Vec3 startPosition = hasRecorded ? lastCameraPos : (hasCamera ? camera.position() : null);
        float yaw = hasRecorded ? lastCameraYaw : (hasCamera ? camera.yRot() : player.getYRot());
        float pitch = Mth.clamp(hasRecorded ? lastCameraPitch : (hasCamera ? camera.xRot() : player.getXRot()), -90.0F, 90.0F);
        float fov = hasRecorded ? lastCameraFov : (hasCamera ? camera.getFov() : 0.0F);
        Quaternionfc liveRotation = hasRecorded ? lastCameraRotation : (hasCamera ? camera.rotation() : null);

        Matrix4f bobMatrix = sampleLiveCameraEffects(client, hasRecorded || hasCamera);
        PostCameraEffect effect = computePostCameraEffect(startPosition, yaw, pitch, liveRotation, bobMatrix);
        startPosition = effect.position();

        int requestedSize = config.captureResolution == CaptureResolution.AUTO
            ? chooseFaceSize(client.getMainRenderTarget().height, fov)
            : config.captureResolution.getFaceSize();
        int maxTextureSize = RenderSystem.getDevice().getMaxTextureSize();
        int faceSize = Math.min(requestedSize, maxTextureSize);

        Quaternionf tilt = effect.tilt();
        CapturedView capturedView = new CapturedView(
            CustomPanoramaManager.getWorldKey(client),
            yaw,
            pitch,
            fov,
            tilt.x,
            tilt.y,
            tilt.z,
            tilt.w
        );
        PendingCapture capture = new PendingCapture(capturedView, faceSize);
        isCapturing = true;
        try {
            close();
            captureFaces(client, capture, startPosition);
            Panorama panorama = client.gameRenderer.getPanorama();
            if (panorama != null) {
                ((PanoramaAccessor) panorama).setSpin(0.0F);
                CustomPanoramaManager.holdSpin();
            }
            capture.submittedAt = System.nanoTime();
            pendingCapture = capture;
            return true;
        } catch (Exception e) {
            capture.close();
            ModLogger.error("Failed to capture panorama on disconnect", e);
            return false;
        } finally {
            activeFrameGrabber = null;
            captureView = null;
            isCapturing = false;
        }
    }

    public static CameraView getCaptureView(Camera camera) {
        if (captureView == null || camera != Minecraft.getInstance().gameRenderer.getMainCamera()) {
            return null;
        }
        return captureView;
    }

    public static void onWorldFrameRendered(RenderTarget target) {
        Consumer<RenderTarget> grabber = activeFrameGrabber;
        if (grabber != null) {
            grabber.accept(target);
        }
    }

    static int chooseFaceSize(int framebufferHeight, float fov) {
        float menuFov = fov > 0.0F && fov < 180.0F ? fov : 85.0F;
        // a 90-degree face needs more pixels when the same view is shown at a narrower FOV
        double pixels = framebufferHeight / Math.tan(Math.toRadians(menuFov) / 2.0);
        double boundedPixels = Mth.clamp(pixels, CaptureResolution.STANDARD.getFaceSize(), CaptureResolution.HIGH.getFaceSize());
        return (int) Math.ceil(boundedPixels / FACE_SIZE_STEP) * FACE_SIZE_STEP;
    }

    private static void captureFaces(Minecraft client, PendingCapture capture, Vec3 position) {
        int windowWidth = client.getWindow().getWidth();
        int windowHeight = client.getWindow().getHeight();
        RenderTarget target = client.getMainRenderTarget();
        int targetWidth = target.width;
        int targetHeight = target.height;
        float yaw = capture.view.yaw();
        Camera camera = client.gameRenderer.getMainCamera();
        boolean wasPanoramic = camera.isPanoramicMode();
        boolean renderBlockOutline = ((GameRendererAccessor) client.gameRenderer).isRenderBlockOutline();
        boolean shadersActive = IrisCompat.isShaderPackInUse();
        int faceSize = capture.faceSize;
        int faceBytes = faceSize * faceSize * Integer.BYTES;

        boolean resized = false;
        GpuTexture cubemapTexture = null;
        GpuTextureView cubemapView = null;
        int readFbo = 0;
        try {
            client.gameRenderer.setRenderBlockOutline(false);
            if (!wasPanoramic) {
                camera.enablePanoramicMode();
            }

            resized = true;
            client.getWindow().setWidth(faceSize);
            client.getWindow().setHeight(faceSize);
            client.gameRenderer.resize(faceSize, faceSize);

            requireRgba8ColorTexture(target);

            GpuDevice device = RenderSystem.getDevice();
            capture.buffer = device.createBuffer(
                () -> "Panorama capture",
                GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST,
                (long) faceBytes * FACE_COUNT
            );

            cubemapTexture = CustomCubeMapTexture.createCubemapTexture(device, CustomPanoramaManager.CUSTOM_PANORAMA_ID, faceSize);
            cubemapView = device.createTextureView(cubemapTexture);
            readFbo = "OpenGL".equals(device.getBackendName()) ? GL30C.glGenFramebuffers() : 0;
            final GpuTexture targetCubemap = cubemapTexture;
            final int fbo = readFbo;

            DeltaTracker frozenDeltaTracker = freezeDeltaTracker(client.getDeltaTracker());
            boolean resizedForCapture = windowWidth != faceSize || windowHeight != faceSize
                || targetWidth != faceSize || targetHeight != faceSize;
            // shaders run two orthogonal warmups so cleared buffers and temporal history flush before face 0
            // without shaders a single warmup handles mods that lazily reallocate targets on the first resized frame
            for (float warmupYaw : warmupYaws(yaw, shadersActive, resizedForCapture)) {
                position = renderCaptureFrame(client, frozenDeltaTracker, new CameraView(position, warmupYaw, 0.0F, 90.0F), null);
            }

            for (int i = 0; i < FACE_COUNT; i++) {
                float faceYaw = switch (i) {
                    case 1 -> Mth.wrapDegrees(yaw + 90.0F);
                    case 2 -> Mth.wrapDegrees(yaw + 180.0F);
                    case 3 -> Mth.wrapDegrees(yaw - 90.0F);
                    default -> Mth.wrapDegrees(yaw);
                };
                float facePitch = switch (i) {
                    case 4 -> -90.0F;
                    case 5 -> 90.0F;
                    default -> 0.0F;
                };
                long faceOffset = (long) i * faceBytes;
                int layer = CustomCubeMapTexture.faceToLayer(i);
                boolean isLastFace = i == FACE_COUNT - 1;
                boolean[] faceGrabbed = new boolean[1];

                position = renderCaptureFrame(
                    client,
                    frozenDeltaTracker,
                    new CameraView(position, faceYaw, facePitch, 90.0F),
                    renderedTarget -> {
                        GpuTexture colorTexture = requireRgba8ColorTexture(renderedTarget);
                        device.createCommandEncoder().copyTextureToBuffer(colorTexture, capture.buffer, faceOffset, NO_OP, 0);
                        CustomCubeMapTexture.copyFaceOnGpu(fbo, colorTexture, targetCubemap, layer, faceSize);
                        if (isLastFace) {
                            capture.fence = device.createCommandEncoder().createFence();
                        }
                        faceGrabbed[0] = true;
                    }
                );
                if (!faceGrabbed[0]) {
                    throw new IllegalStateException("Panorama capture frame hook did not run for face " + i);
                }
            }

            CustomPanoramaManager.activateCapture(cubemapTexture, cubemapView, capture.view);
            cubemapTexture = null;
            cubemapView = null;
        } finally {
            if (!wasPanoramic) {
                camera.disablePanoramicMode();
            }
            client.gameRenderer.setRenderBlockOutline(renderBlockOutline);
            if (readFbo != 0) {
                GL30C.glDeleteFramebuffers(readFbo);
            }
            try {
                try {
                    if (cubemapView != null) {
                        cubemapView.close();
                    }
                } finally {
                    if (cubemapTexture != null) {
                        cubemapTexture.close();
                    }
                }
            } finally {
                if (resized) {
                    client.getWindow().setWidth(windowWidth);
                    client.getWindow().setHeight(windowHeight);
                    if (targetWidth > 0 && targetHeight > 0) {
                        client.gameRenderer.resize(targetWidth, targetHeight);
                    }
                }
            }
        }
    }

    static float[] warmupYaws(float yaw, boolean shadersActive, boolean resizedForCapture) {
        if (shadersActive) {
            return new float[] { Mth.wrapDegrees(yaw + 180.0F), Mth.wrapDegrees(yaw - 90.0F) };
        }
        if (resizedForCapture) {
            return new float[] { Mth.wrapDegrees(yaw) };
        }
        return new float[0];
    }

    static DeltaTracker freezeDeltaTracker(DeltaTracker source) {
        float partialTick = source.getGameTimeDeltaPartialTick(false);
        float partialTickIgnoreFreeze = source.getGameTimeDeltaPartialTick(true);
        return new DeltaTracker() {
            @Override
            public float getGameTimeDeltaTicks() {
                return 0.0F;
            }

            @Override
            public float getGameTimeDeltaPartialTick(boolean ignoreFreeze) {
                return ignoreFreeze ? partialTickIgnoreFreeze : partialTick;
            }

            @Override
            public float getRealtimeDeltaTicks() {
                return 0.0F;
            }
        };
    }

    private static Vec3 renderCaptureFrame(
        Minecraft client,
        DeltaTracker deltaTracker,
        CameraView view,
        Consumer<RenderTarget> onWorldRendered
    ) {
        captureView = view;
        activeFrameGrabber = onWorldRendered;
        try {
            Vec3 position;
            try (Gizmos.TemporaryCollection ignored = client.levelRenderer.collectPerFrameGizmos()) {
                client.gameRenderer.update(deltaTracker, true);
                position = client.gameRenderer.getMainCamera().position();
                client.gameRenderer.extract(deltaTracker, true);
                RenderSystem.executePendingTasks();
                client.gameRenderer.render(deltaTracker, true);
            }
            resetCaptureUniforms();
            client.levelRenderer.endFrame();
            return position;
        } finally {
            activeFrameGrabber = null;
            captureView = null;
        }
    }

    private static void resetCaptureUniforms() {
        RenderSystem.getDynamicUniforms().reset();
        if ("OpenGL".equals(RenderSystem.getDevice().getBackendName())) {
            // flush the buffer reuse fences before a later face waits on them
            GL11C.glFlush();
        }
    }

    private static GpuTexture requireRgba8ColorTexture(RenderTarget target) {
        GpuTexture colorTexture = target.getColorTexture();
        if (colorTexture == null || colorTexture.getFormat() != TextureFormat.RGBA8) {
            throw new IllegalStateException("Panorama capture requires an RGBA8 main render target");
        }
        return colorTexture;
    }

    public static void processPendingCapture() {
        processPendingCapture(false);
    }

    private static void processPendingCapture(boolean shuttingDown) {
        PendingCapture capture = pendingCapture;
        if (capture == null) {
            return;
        }

        ByteBuffer rawPixels = null;
        try {
            long remaining = READBACK_TIMEOUT - (System.nanoTime() - capture.submittedAt);
            if (!capture.fence.awaitCompletion(shuttingDown ? Math.max(0L, remaining) : 0L)) {
                if (shuttingDown || remaining <= 0L) {
                    throw new IllegalStateException("Timed out waiting for panorama readback");
                }
                return;
            }
            pendingCapture = null;
            try (capture) {
                try (GpuBuffer.MappedView view = RenderSystem.getDevice().createCommandEncoder().mapBuffer(capture.buffer, true, false)) {
                    int totalBytes = capture.faceSize * capture.faceSize * Integer.BYTES * FACE_COUNT;
                    rawPixels = MemoryUtil.memAlloc(totalBytes);
                    rawPixels.put(0, view.data(), 0, totalBytes);
                }
            }
            PanoramaStorage.queueSave(rawPixels, capture.faceSize, capture.view);
            rawPixels = null;
        } catch (Exception e) {
            if (pendingCapture == capture) {
                close();
            }
            ModLogger.error("Failed to finish panorama capture", e);
        } finally {
            if (rawPixels != null) {
                MemoryUtil.memFree(rawPixels);
            }
        }
    }

    public static void finishOnShutdown() {
        try {
            processPendingCapture(true);
        } finally {
            clearLiveCamera();
            close();
            PanoramaStorage.awaitPendingSaves();
        }
    }

    public static void close() {
        PendingCapture capture = pendingCapture;
        pendingCapture = null;
        if (capture != null) {
            capture.close();
        }
    }

    private static Matrix4f sampleLiveCameraEffects(Minecraft client, boolean hasLiveView) {
        if (!hasLiveView || client.gameRenderer == null) {
            return null;
        }
        GameRendererAccessor accessor = (GameRendererAccessor) client.gameRenderer;
        GameRenderState renderState = accessor.immersivepanoramas$getGameRenderState();
        if (renderState == null || renderState.levelRenderState == null
            || renderState.levelRenderState.cameraRenderState == null) {
            return null;
        }
        CameraRenderState cameraState = renderState.levelRenderState.cameraRenderState;
        PoseStack poseStack = new PoseStack();
        accessor.invokeBobHurt(cameraState, poseStack);
        if (renderState.optionsRenderState != null && renderState.optionsRenderState.bobView) {
            accessor.invokeBobView(cameraState, poseStack);
        }
        return new Matrix4f(poseStack.last().pose());
    }

    static PostCameraEffect computePostCameraEffect(
        Vec3 position,
        float yaw,
        float pitch,
        Quaternionfc cameraRotation,
        Matrix4fc bobMatrix
    ) {
        Quaternionf levelRot = new Quaternionf().rotationYXZ(
            (float) Math.PI - yaw * Mth.DEG_TO_RAD,
            -pitch * Mth.DEG_TO_RAD,
            0.0F
        );
        Quaternionf camRot = isValidQuaternion(cameraRotation)
            ? new Quaternionf(cameraRotation).normalize()
            : new Quaternionf(levelRot);
        Quaternionf camExtra = new Quaternionf(camRot).conjugate().mul(levelRot).normalize();

        Quaternionf bobRot = new Quaternionf();
        Vec3 effectivePosition = position;
        if (bobMatrix != null) {
            Quaternionf parsedBobRot = bobMatrix.getUnnormalizedRotation(new Quaternionf());
            if (isValidQuaternion(parsedBobRot)) {
                bobRot.set(parsedBobRot).normalize();
            }
            if (position != null) {
                Vector3f translation = bobMatrix.getTranslation(new Vector3f());
                if (Float.isFinite(translation.x) && Float.isFinite(translation.y) && Float.isFinite(translation.z)
                    && translation.lengthSquared() <= 4.0F) {
                    Vector3f worldOffset = new Vector3f(translation);
                    new Quaternionf(bobRot).conjugate().transform(worldOffset);
                    camRot.transform(worldOffset);
                    effectivePosition = position.subtract(worldOffset.x, worldOffset.y, worldOffset.z);
                }
            }
        }

        Quaternionf totalTilt = new Quaternionf(bobRot).mul(camExtra).normalize();
        if (totalTilt.w < 0.0F) {
            totalTilt.mul(-1.0F);
        }
        return new PostCameraEffect(effectivePosition, totalTilt);
    }

    private static boolean isValidQuaternion(Quaternionfc q) {
        return q != null
            && Float.isFinite(q.x()) && Float.isFinite(q.y()) && Float.isFinite(q.z()) && Float.isFinite(q.w())
            && q.lengthSquared() > 1.0E-6F;
    }

    record PostCameraEffect(Vec3 position, Quaternionf tilt) {}

    public record CameraView(Vec3 position, float yaw, float pitch, float fov) {}

    private static final class PendingCapture implements AutoCloseable {
        private final CapturedView view;
        private final int faceSize;
        private long submittedAt;
        private GpuBuffer buffer;
        private GpuFence fence;

        private PendingCapture(CapturedView view, int faceSize) {
            this.view = view;
            this.faceSize = faceSize;
        }

        @Override
        public void close() {
            try {
                if (fence != null) {
                    fence.close();
                }
            } finally {
                if (buffer != null) {
                    buffer.close();
                }
            }
        }
    }
}
