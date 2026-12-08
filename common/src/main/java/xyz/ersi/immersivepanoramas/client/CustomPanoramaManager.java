package xyz.ersi.immersivepanoramas.client;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.CubeMap;
import net.minecraft.client.renderer.PanoramaRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.storage.LevelResource;
import org.joml.Quaternionf;
import xyz.ersi.immersivepanoramas.client.CustomCubeMapTexture.FaceTexture;
import xyz.ersi.immersivepanoramas.client.PanoramaStorage.DecodedPanorama;
import xyz.ersi.immersivepanoramas.client.config.ModConfig;
import xyz.ersi.immersivepanoramas.mixin.client.PanoramaAccessor;

import java.util.Locale;
import java.util.concurrent.CompletableFuture;

public class CustomPanoramaManager {
    public static final ResourceLocation CUSTOM_PANORAMA_ID = new ResourceLocation("immersivepanoramas", "panorama");

    private static final Object LOAD_LOCK = new Object();

    private static CubeMap customCubeMap;
    private static CustomCubeMapTexture customTexture;
    private static CapturedView capturedView;
    private static PanoramaRenderer activePanorama;
    private static CompletableFuture<Void> pendingStartupLoad;
    private static DecodedPanorama readyStartupLoad;
    private static int loadGeneration;
    private static boolean closed;
    private static boolean spinHeld;
    private static boolean skipNextSpinFrame;
    private static int disconnectDepth;

    public static float getSavedPitch() {
        return capturedView == null ? 10.0F : capturedView.pitch();
    }

    public static String getWorldKey(Minecraft client) {
        if (client.level == null) {
            return null;
        }
        String world;
        if (client.getSingleplayerServer() != null) {
            world = "world:" + client.getSingleplayerServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        } else if (client.getCurrentServer() != null) {
            world = "server:" + client.getCurrentServer().ip.trim().toLowerCase(Locale.ROOT);
        } else {
            return null;
        }
        return world + "|" + client.level.dimension().location();
    }

    public static void init(Minecraft client) {
        if (ModConfig.isDisabledByConflict()) {
            ModLogger.LOGGER.info("{} detected; disabling Immersive Panoramas to avoid conflicts.",
                ModConfig.getConflictingModName());
            return;
        }
        ensureInitialized(client);

        final int gen;
        synchronized (LOAD_LOCK) {
            closed = false;
            gen = ++loadGeneration;
            discardReadyLoadLocked();
            pendingStartupLoad = null;
        }

        CompletableFuture<Void> loadTask = CompletableFuture
            .supplyAsync(PanoramaStorage::loadDecoded, Util.ioPool())
            .handle((decoded, error) -> {
                if (error != null) {
                    ModLogger.error("Failed to decode startup panorama", error);
                }
                synchronized (LOAD_LOCK) {
                    if (decoded != null) {
                        if (closed || gen != loadGeneration) {
                            decoded.close();
                        } else {
                            discardReadyLoadLocked();
                            readyStartupLoad = decoded;
                        }
                    }
                }
                return null;
            });

        synchronized (LOAD_LOCK) {
            if (!closed && gen == loadGeneration) {
                pendingStartupLoad = loadTask;
            }
        }
    }

    public static void finishInitialLoad() {
        CompletableFuture<Void> task;
        synchronized (LOAD_LOCK) {
            task = pendingStartupLoad;
            pendingStartupLoad = null;
        }
        if (task != null) {
            task.join();
        }

        DecodedPanorama decoded;
        synchronized (LOAD_LOCK) {
            decoded = readyStartupLoad;
            readyStartupLoad = null;
        }
        if (decoded != null) {
            try (decoded) {
                if (customTexture != null && customTexture.uploadPackedFaces(decoded.packedPixels(), decoded.faceSize())) {
                    capturedView = decoded.view();
                    ModLogger.info("Uploaded startup custom panorama to GPU");
                }
            }
        }
    }

    public static void cancelPendingLoad() {
        synchronized (LOAD_LOCK) {
            loadGeneration++;
            pendingStartupLoad = null;
            discardReadyLoadLocked();
        }
    }

    private static void discardReadyLoadLocked() {
        if (readyStartupLoad != null) {
            readyStartupLoad.close();
            readyStartupLoad = null;
        }
    }

    private static void ensureInitialized(Minecraft client) {
        if (customTexture == null) {
            customTexture = new CustomCubeMapTexture(CUSTOM_PANORAMA_ID, client.getTextureManager());
        }
        if (customCubeMap == null) {
            customCubeMap = new CubeMap(CUSTOM_PANORAMA_ID);
        }
    }

    public static boolean hasCustomPanorama() {
        return customTexture != null && customTexture.isLoaded();
    }

    public static boolean tryRender(Minecraft client, float rotY, float alpha) {
        if (customCubeMap == null || !hasCustomPanorama()) {
            return false;
        }
        customCubeMap.render(client, getSavedPitch(), rotY, alpha);
        return true;
    }

    public static float getPanoramaFov(CubeMap cubeMap, float defaultFov) {
        CapturedView view = capturedView;
        if (cubeMap != customCubeMap || view == null || !(view.fov() > 0.0F && view.fov() < 180.0F)) {
            return defaultFov;
        }
        return view.fov();
    }

    public static Quaternionf getPanoramaTilt(CubeMap cubeMap) {
        CapturedView view = capturedView;
        if (cubeMap != customCubeMap || view == null) {
            return null;
        }
        return view.tiltQuaternion();
    }

    public static void holdSpin() {
        spinHeld = true;
        skipNextSpinFrame = false;
    }

    public static void startSpin() {
        if (spinHeld) {
            skipNextSpinFrame = true;
        }
        spinHeld = false;
    }

    public static boolean isSpinHeld() {
        return spinHeld;
    }

    public static boolean shouldHoldSpin() {
        if (spinHeld) {
            return true;
        }
        if (skipNextSpinFrame) {
            skipNextSpinFrame = false;
            return true;
        }
        return false;
    }

    public static void beginDisconnect() {
        disconnectDepth++;
    }

    public static void endDisconnect() {
        if (disconnectDepth > 0) {
            disconnectDepth--;
        }
    }

    public static boolean isDisconnecting() {
        return disconnectDepth > 0;
    }

    static void activateCapture(Minecraft client, FaceTexture[] textures, CapturedView view) {
        cancelPendingLoad();
        ensureInitialized(client);
        customTexture.adoptFaces(textures);
        capturedView = view;
        ModLogger.info("Activated GPU-captured custom panorama");
    }

    public static void applyPanoramaRotation(Minecraft client) {
        CapturedView view = capturedView;
        if (client.player == null || !ModConfig.getInstance().alignPlayerRotation || !hasCustomPanorama()
            || view == null || view.worldKey() == null || !view.worldKey().equals(getWorldKey(client))) {
            return;
        }

        float currentSpin = getSpin();

        float targetYaw = Mth.wrapDegrees(view.yaw() + currentSpin);
        client.player.setYRot(targetYaw);
        client.player.yRotO = targetYaw;
        client.player.setYHeadRot(targetYaw);
        client.player.yHeadRotO = targetYaw;
        client.player.setYBodyRot(targetYaw);
        client.player.yBodyRotO = targetYaw;
        client.player.setXRot(view.pitch());
        client.player.xRotO = view.pitch();
        client.player.yBob = targetYaw;
        client.player.yBobO = targetYaw;
        client.player.xBob = view.pitch();
        client.player.xBobO = view.pitch();
        ModLogger.info("Aligned player with panorama at yaw {}° and pitch {}°", targetYaw, view.pitch());
    }

    public static void trackPanorama(PanoramaRenderer panorama) {
        if (activePanorama != null && activePanorama != panorama) {
            ((PanoramaAccessor) panorama).setSpin(getSpin());
        }
        activePanorama = panorama;
    }

    static PanoramaRenderer getActivePanorama() {
        return activePanorama;
    }

    static void resetSpin() {
        if (activePanorama != null) {
            ((PanoramaAccessor) activePanorama).setSpin(0.0F);
        }
    }

    private static float getSpin() {
        return activePanorama == null ? 0.0F : ((PanoramaAccessor) activePanorama).getSpin();
    }

    public static void close() {
        synchronized (LOAD_LOCK) {
            closed = true;
            loadGeneration++;
            pendingStartupLoad = null;
            discardReadyLoadLocked();
        }
        capturedView = null;
        spinHeld = false;
        skipNextSpinFrame = false;
        disconnectDepth = 0;
        customCubeMap = null;
        if (customTexture != null) {
            customTexture.close();
            customTexture = null;
        }
        activePanorama = null;
    }

    record CapturedView(
        String worldKey,
        float yaw,
        float pitch,
        float fov,
        float tiltX,
        float tiltY,
        float tiltZ,
        float tiltW
    ) {
        CapturedView(String worldKey, float yaw, float pitch, float fov) {
            this(worldKey, yaw, pitch, fov, 0.0F, 0.0F, 0.0F, 1.0F);
        }

        Quaternionf tiltQuaternion() {
            if (!Float.isFinite(tiltX) || !Float.isFinite(tiltY) || !Float.isFinite(tiltZ) || !Float.isFinite(tiltW)) {
                return null;
            }
            float lenSq = tiltX * tiltX + tiltY * tiltY + tiltZ * tiltZ + tiltW * tiltW;
            if (lenSq < 1.0E-6F) {
                return null;
            }
            float invLen = (float) (1.0 / Math.sqrt(lenSq));
            float x = tiltX * invLen;
            float y = tiltY * invLen;
            float z = tiltZ * invLen;
            float w = tiltW * invLen;
            if (Math.abs(x) < 1.0E-5F && Math.abs(y) < 1.0E-5F && Math.abs(z) < 1.0E-5F) {
                return null;
            }
            return new Quaternionf(x, y, z, w);
        }
    }
}
