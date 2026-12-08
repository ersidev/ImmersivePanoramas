package xyz.ersi.immersivepanoramas.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.system.MemoryUtil;
import xyz.ersi.immersivepanoramas.client.CustomCubeMapTexture.FaceTexture;
import xyz.ersi.immersivepanoramas.client.CustomPanoramaManager.CapturedView;
import xyz.ersi.immersivepanoramas.client.config.ModConfig;
import xyz.ersi.immersivepanoramas.client.config.ModConfig.CaptureResolution;
import xyz.ersi.immersivepanoramas.mixin.client.GameRendererAccessor;
import xyz.ersi.immersivepanoramas.mixin.client.PanoramaAccessor;
import xyz.ersi.immersivepanoramas.mixin.client.ScreenAccessor;

import java.nio.ByteBuffer;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public class PanoramaCapture {
    private static final int FACE_SIZE_STEP = 64;
    static final int FACE_COUNT = 6;
    private static final long READBACK_TIMEOUT = TimeUnit.SECONDS.toNanos(10);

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
        boolean hasCamera = !hasRecorded && camera.isInitialized() && !client.gameRenderer.isPanoramicMode();
        Vec3 startPosition = hasRecorded ? lastCameraPos : (hasCamera ? camera.getPosition() : null);
        float yaw = hasRecorded ? lastCameraYaw : (hasCamera ? camera.getYRot() : player.getYRot());
        float pitch = Mth.clamp(hasRecorded ? lastCameraPitch : (hasCamera ? camera.getXRot() : player.getXRot()), -90.0F, 90.0F);
        float livePartialTick = client.getTimer().getGameTimeDeltaPartialTick(false);
        float fov = hasRecorded ? lastCameraFov
            : (hasCamera ? (float) ((GameRendererAccessor) client.gameRenderer).captureFov(camera, livePartialTick, true) : 0.0F);
        Quaternionfc liveRotation = hasRecorded ? lastCameraRotation : (hasCamera ? camera.rotation() : null);

        Matrix4f bobMatrix = sampleLiveCameraEffects(client, hasRecorded || hasCamera, livePartialTick);
        PostCameraEffect effect = computePostCameraEffect(startPosition, yaw, pitch, liveRotation, bobMatrix);
        startPosition = effect.position();

        int requestedSize = config.captureResolution == CaptureResolution.AUTO
            ? chooseFaceSize(client.getMainRenderTarget().height, fov)
            : config.captureResolution.getFaceSize();
        int maxTextureSize = RenderSystem.maxSupportedTextureSize();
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
            ((PanoramaAccessor) ScreenAccessor.getPanorama()).setSpin(0.0F);
            CustomPanoramaManager.holdSpin();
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
        boolean wasPanoramic = client.gameRenderer.isPanoramicMode();
        boolean renderBlockOutline = ((GameRendererAccessor) client.gameRenderer).isRenderBlockOutline();
        boolean shadersActive = IrisCompat.isShaderPackInUse();
        int faceSize = capture.faceSize;
        int faceBytes = faceSize * faceSize * Integer.BYTES;

        int previousPackBuffer = GL32C.glGetInteger(GL32C.GL_PIXEL_PACK_BUFFER_BINDING);
        boolean resized = false;
        FaceTexture[] faceTextures = null;
        int drawFbo = 0;
        try {
            client.gameRenderer.setRenderBlockOutline(false);
            if (!wasPanoramic) {
                client.gameRenderer.setPanoramicMode(true);
                client.levelRenderer.graphicsChanged();
            }

            resized = true;
            client.getWindow().setWidth(faceSize);
            client.getWindow().setHeight(faceSize);
            target.resize(faceSize, faceSize, Minecraft.ON_OSX);
            client.gameRenderer.resize(faceSize, faceSize);

            capture.buffer = GL32C.glGenBuffers();
            GL32C.glBindBuffer(GL32C.GL_PIXEL_PACK_BUFFER, capture.buffer);
            GL32C.glBufferData(GL32C.GL_PIXEL_PACK_BUFFER, (long) faceBytes * FACE_COUNT, GL32C.GL_STREAM_READ);
            GL32C.glBindBuffer(GL32C.GL_PIXEL_PACK_BUFFER, previousPackBuffer);

            faceTextures = CustomCubeMapTexture.allocateFaceTextures(faceSize);
            drawFbo = GL30C.glGenFramebuffers();
            final FaceTexture[] targetFaces = faceTextures;
            final int fbo = drawFbo;

            DeltaTracker frozenDeltaTracker = freezeDeltaTracker(client.getTimer());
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
                int faceIndex = i;
                long faceOffset = (long) i * faceBytes;
                boolean[] faceGrabbed = new boolean[1];

                position = renderCaptureFrame(
                    client,
                    frozenDeltaTracker,
                    new CameraView(position, faceYaw, facePitch, 90.0F),
                    renderedTarget -> {
                        renderedTarget.bindWrite(false);
                        int prevPack = GL32C.glGetInteger(GL32C.GL_PIXEL_PACK_BUFFER_BINDING);
                        GL32C.glBindBuffer(GL32C.GL_PIXEL_PACK_BUFFER, capture.buffer);
                        try {
                            GL32C.glReadPixels(0, 0, faceSize, faceSize, GL32C.GL_RGBA, GL32C.GL_UNSIGNED_BYTE, faceOffset);
                        } finally {
                            GL32C.glBindBuffer(GL32C.GL_PIXEL_PACK_BUFFER, prevPack);
                        }
                        CustomCubeMapTexture.blitFaceFromTarget(fbo, renderedTarget, targetFaces[faceIndex], faceSize);
                        faceGrabbed[0] = true;
                    }
                );
                if (!faceGrabbed[0]) {
                    throw new IllegalStateException("Panorama capture frame hook did not run for face " + i);
                }
            }

            capture.fence = GL32C.glFenceSync(GL32C.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            if (capture.fence == 0) {
                throw new IllegalStateException("Could not fence panorama readback");
            }

            CustomPanoramaManager.activateCapture(client, faceTextures, capture.view);
            faceTextures = null;
        } finally {
            if (!wasPanoramic) {
                client.gameRenderer.setPanoramicMode(false);
                client.levelRenderer.graphicsChanged();
            }
            client.gameRenderer.setRenderBlockOutline(renderBlockOutline);
            try {
                try {
                    if (drawFbo != 0) {
                        GL30C.glDeleteFramebuffers(drawFbo);
                    }
                } finally {
                    CustomCubeMapTexture.releaseAll(faceTextures);
                }
            } finally {
                if (resized) {
                    client.getWindow().setWidth(windowWidth);
                    client.getWindow().setHeight(windowHeight);
                    // shader post-processing and per-buffer blend overrides can desync glstatemanager from real gl state
                    RenderSystem.depthMask(true);
                    GL11C.glDepthMask(true);
                    RenderSystem.colorMask(true, true, true, true);
                    GL11C.glColorMask(true, true, true, true);
                    if (targetWidth > 0 && targetHeight > 0) {
                        target.resize(targetWidth, targetHeight, Minecraft.ON_OSX);
                        client.gameRenderer.resize(targetWidth, targetHeight);
                    }
                    target.bindWrite(true);
                    RenderSystem.disableBlend();
                    GL11C.glDisable(GL11C.GL_BLEND);
                    RenderSystem.defaultBlendFunc();
                    GL14C.glBlendFuncSeparate(GL11C.GL_SRC_ALPHA, GL11C.GL_ONE_MINUS_SRC_ALPHA, GL11C.GL_ONE, GL11C.GL_ZERO);
                    RenderSystem.depthFunc(GL11C.GL_LEQUAL);
                    RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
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
        boolean prevNoRender = client.noRender;
        try {
            client.noRender = false;
            // shader post-processing can leave depth writes disabled
            RenderSystem.depthMask(true);
            client.getMainRenderTarget().bindWrite(true);
            client.gameRenderer.render(deltaTracker, true);
            return client.gameRenderer.getMainCamera().getPosition();
        } finally {
            client.noRender = prevNoRender;
            activeFrameGrabber = null;
            captureView = null;
        }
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
            int status = GL32C.glClientWaitSync(capture.fence, GL32C.GL_SYNC_FLUSH_COMMANDS_BIT,
                shuttingDown ? Math.max(0L, remaining) : 0L);
            if (status == GL32C.GL_WAIT_FAILED) {
                throw new IllegalStateException("Could not wait for panorama readback");
            }
            if (status == GL32C.GL_TIMEOUT_EXPIRED) {
                if (shuttingDown || remaining <= 0L) {
                    throw new IllegalStateException("Timed out waiting for panorama readback");
                }
                return;
            }
            pendingCapture = null;
            int totalBytes = capture.faceSize * capture.faceSize * Integer.BYTES * FACE_COUNT;
            try (capture) {
                int previousPackBuffer = GL32C.glGetInteger(GL32C.GL_PIXEL_PACK_BUFFER_BINDING);
                GL32C.glBindBuffer(GL32C.GL_PIXEL_PACK_BUFFER, capture.buffer);
                try {
                    ByteBuffer pixels = GL32C.glMapBufferRange(GL32C.GL_PIXEL_PACK_BUFFER, 0, totalBytes, GL32C.GL_MAP_READ_BIT);
                    if (pixels == null) {
                        throw new IllegalStateException("Could not map panorama readback");
                    }
                    try {
                        rawPixels = MemoryUtil.memAlloc(totalBytes);
                        rawPixels.put(0, pixels, 0, totalBytes);
                    } finally {
                        GL32C.glUnmapBuffer(GL32C.GL_PIXEL_PACK_BUFFER);
                    }
                } finally {
                    GL32C.glBindBuffer(GL32C.GL_PIXEL_PACK_BUFFER, previousPackBuffer);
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

    private static Matrix4f sampleLiveCameraEffects(Minecraft client, boolean hasLiveView, float partialTick) {
        if (!hasLiveView || client.gameRenderer == null) {
            return null;
        }
        PoseStack poseStack = new PoseStack();
        GameRendererAccessor accessor = (GameRendererAccessor) client.gameRenderer;
        accessor.invokeBobHurt(poseStack, partialTick);
        if (client.options.bobView().get()) {
            accessor.invokeBobView(poseStack, partialTick);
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
        private int buffer;
        private long fence;

        private PendingCapture(CapturedView view, int faceSize) {
            this.view = view;
            this.faceSize = faceSize;
        }

        @Override
        public void close() {
            try {
                if (fence != 0) {
                    GL32C.glDeleteSync(fence);
                }
            } finally {
                if (buffer != 0) {
                    GL32C.glDeleteBuffers(buffer);
                }
            }
        }
    }
}
