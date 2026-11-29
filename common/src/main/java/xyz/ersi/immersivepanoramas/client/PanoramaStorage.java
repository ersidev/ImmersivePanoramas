package xyz.ersi.immersivepanoramas.client;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.Util;
import org.lwjgl.system.MemoryUtil;
import xyz.ersi.immersivepanoramas.client.CustomPanoramaManager.CapturedView;
import xyz.ersi.immersivepanoramas.mixin.client.NativeImageAccessor;
import xyz.ersi.immersivepanoramas.platform.Services;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

final class PanoramaStorage {
    private static final Gson GSON = new Gson();
    private static final String CURRENT_FILE = "current";
    private static final String VIEW_FILE = "view.json";
    private static final String LOCK_FILE = ".capture.lock";
    private static final String CAPTURE_PREFIX = "capture-";
    private static final String PENDING_SUFFIX = ".pending";
    private static final Pattern CAPTURE_NAME = Pattern.compile(CAPTURE_PREFIX + "[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private static final long SHUTDOWN_SAVE_TIMEOUT = TimeUnit.SECONDS.toNanos(15);

    private static SavedCapture queuedSave;
    private static boolean saveWorkerRunning;

    private PanoramaStorage() {}

    static DecodedPanorama loadDecoded() {
        return loadDecoded(panoramaDirectory(), legacyPanoramaDirectory());
    }

    static DecodedPanorama loadDecoded(Path root, Path legacyRoot) {
        migrateLegacyDirectory(legacyRoot, root);
        cleanAbandonedCaptures(root);
        Path currentFile = root.resolve(CURRENT_FILE);
        if (Files.exists(currentFile, LinkOption.NOFOLLOW_LINKS)) {
            Path published = readPublishedDirectory(root);
            if (published != null) {
                CapturedView view = readView(published);
                DecodedPanorama decoded = decodeDirectory(published, view);
                if (decoded != null) {
                    return decoded;
                }
                // another instance may have replaced this save during loading
                Path latest = readPublishedDirectory(root);
                if (latest != null && !latest.equals(published)) {
                    view = readView(latest);
                    decoded = decodeDirectory(latest, view);
                    if (decoded != null) {
                        return decoded;
                    }
                }
            }
            return null;
        }
        return decodeDirectory(root, readView(root));
    }

    private static DecodedPanorama decodeDirectory(Path dir, CapturedView view) {
        if (!Files.isDirectory(dir)) {
            return null;
        }
        for (int i = 0; i < PanoramaCapture.FACE_COUNT; i++) {
            if (!Files.isRegularFile(dir.resolve(faceFileName(i)))) {
                return null;
            }
        }

        ByteBuffer packedPixels = null;
        try (InputStream firstIn = Files.newInputStream(dir.resolve(faceFileName(0)));
             NativeImage first = NativeImage.read(firstIn)) {
            int faceSize = first.getWidth();
            if (faceSize <= 0 || first.getHeight() != faceSize) {
                throw new IllegalArgumentException("Panorama faces must be square");
            }
            long faceBytesLong = (long) faceSize * faceSize * Integer.BYTES;
            long totalBytesLong = faceBytesLong * PanoramaCapture.FACE_COUNT;
            if (totalBytesLong > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("Panorama exceeds maximum buffer size");
            }
            int facePixelCount = faceSize * faceSize;
            packedPixels = MemoryUtil.memAlloc((int) totalBytesLong);
            IntBuffer dst = packedPixels.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();

            copyOpaquePixels(first, dst, 0, facePixelCount);
            for (int i = 1; i < PanoramaCapture.FACE_COUNT; i++) {
                try (InputStream in = Files.newInputStream(dir.resolve(faceFileName(i)));
                     NativeImage face = NativeImage.read(in)) {
                    if (face.getWidth() != faceSize || face.getHeight() != faceSize) {
                        throw new IllegalArgumentException("Panorama faces must have matching square dimensions");
                    }
                    copyOpaquePixels(face, dst, i * facePixelCount, facePixelCount);
                }
            }

            DecodedPanorama result = new DecodedPanorama(packedPixels, faceSize, view);
            packedPixels = null;
            ModLogger.info("Decoded custom world panorama from {}", dir);
            return result;
        } catch (Exception e) {
            ModLogger.error("Failed to decode custom panorama from directory {}", dir, e);
            return null;
        } finally {
            if (packedPixels != null) {
                MemoryUtil.memFree(packedPixels);
            }
        }
    }

    private static void copyOpaquePixels(NativeImage face, IntBuffer dst, int dstOffset, int pixelCount) {
        IntBuffer src = pixels(face).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        for (int p = 0; p < pixelCount; p++) {
            dst.put(dstOffset + p, src.get(p) | 0xFF000000);
        }
    }

    static CapturedView readView(Path directory) {
        try (Reader reader = Files.newBufferedReader(directory.resolve(VIEW_FILE))) {
            CapturedView view = GSON.fromJson(reader, CapturedView.class);
            if (view != null && Float.isFinite(view.yaw()) && Math.abs(view.pitch()) <= 90.0F && Float.isFinite(view.fov())) {
                return view;
            }
            ModLogger.warn("Invalid panorama view in {}", directory);
        } catch (NoSuchFileException e) {
            // older panoramas only contain the face images
        } catch (IOException | JsonParseException e) {
            ModLogger.warn("Failed to read panorama view from {}", directory, e);
        }
        return null;
    }

    static synchronized void queueSave(ByteBuffer rawPixels, int faceSize, CapturedView view) {
        // the writer owns its active capture, only the waiting capture can be replaced here
        if (queuedSave != null) {
            MemoryUtil.memFree(queuedSave.rawPixels());
        }
        queuedSave = new SavedCapture(rawPixels, faceSize, view);
        if (!saveWorkerRunning) {
            saveWorkerRunning = true;
            try {
                Util.ioPool().execute(PanoramaStorage::drainSaves);
            } catch (RuntimeException | Error e) {
                MemoryUtil.memFree(queuedSave.rawPixels());
                queuedSave = null;
                saveWorkerRunning = false;
                throw e;
            }
        }
    }

    static synchronized void awaitPendingSaves() {
        long deadline = System.nanoTime() + SHUTDOWN_SAVE_TIMEOUT;
        while (saveWorkerRunning) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0L) {
                ModLogger.warn("Timed out waiting for panorama save on shutdown");
                return;
            }
            try {
                TimeUnit.NANOSECONDS.timedWait(PanoramaStorage.class, remaining);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                ModLogger.warn("Interrupted while waiting for panorama save on shutdown");
                return;
            }
        }
    }

    private static void drainSaves() {
        try {
            SavedCapture save;
            while ((save = takeNextSave()) != null) {
                try {
                    writeCapture(panoramaDirectory(), save.rawPixels(), save.faceSize(), save.view());
                } catch (IOException | RuntimeException e) {
                    ModLogger.error("Failed to save panorama", e);
                } finally {
                    MemoryUtil.memFree(save.rawPixels());
                }
            }
        } catch (RuntimeException | Error e) {
            synchronized (PanoramaStorage.class) {
                if (queuedSave != null) {
                    MemoryUtil.memFree(queuedSave.rawPixels());
                    queuedSave = null;
                }
                saveWorkerRunning = false;
                PanoramaStorage.class.notifyAll();
            }
            throw e;
        }
    }

    private static synchronized SavedCapture takeNextSave() {
        SavedCapture save = queuedSave;
        queuedSave = null;
        if (save == null) {
            saveWorkerRunning = false;
            PanoramaStorage.class.notifyAll();
        }
        return save;
    }

    static void writeCapture(Path root, ByteBuffer rawPixels, int faceSize, CapturedView view) throws IOException {
        Files.createDirectories(root);
        try (FileChannel channel = openSaveLock(root); FileLock lock = channel.lock()) {
            publish(root, null, capture -> {
                encodeAllFacesParallel(rawPixels, faceSize, capture);
                Files.writeString(capture.resolve(VIEW_FILE), GSON.toJson(view));
            });
        }
    }

    private static FileChannel openSaveLock(Path root) throws IOException {
        return FileChannel.open(root.resolve(LOCK_FILE), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
    }

    private static void publish(Path root, String preferredName, CaptureWriter writer) throws IOException {
        String name = preferredName != null ? preferredName : CAPTURE_PREFIX + UUID.randomUUID();
        Path capture = root.resolve(name);
        Path marker = root.resolve("." + name + PENDING_SUFFIX);
        Files.writeString(marker, name, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        boolean published = false;
        try {
            Files.createDirectory(capture);
            writer.write(capture);

            Path previous = readPublishedDirectory(root);
            // publish the faces and their view together
            moveReplacing(marker, root.resolve(CURRENT_FILE));
            published = true;
            if (previous != null) {
                deleteCapture(previous, PanoramaCapture.FACE_COUNT);
            }
            deleteCaptureFiles(root, PanoramaCapture.FACE_COUNT);
        } finally {
            if (!published) {
                deleteCapture(capture, PanoramaCapture.FACE_COUNT);
                if (Files.notExists(capture, LinkOption.NOFOLLOW_LINKS)) {
                    deletePath(marker);
                }
            }
        }
    }

    @FunctionalInterface
    private interface CaptureWriter {
        void write(Path captureDir) throws IOException;
    }

    private static void moveReplacing(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void encodeAllFacesParallel(ByteBuffer rawPixels, int faceSize, Path capture) throws IOException {
        AtomicReference<Throwable> firstError = new AtomicReference<>();
        CompletableFuture<?>[] tasks = new CompletableFuture<?>[PanoramaCapture.FACE_COUNT - 1];
        try {
            for (int i = 1; i < PanoramaCapture.FACE_COUNT; i++) {
                int faceIndex = i;
                tasks[i - 1] = CompletableFuture.runAsync(() -> {
                    try {
                        writeFacePng(rawPixels, faceSize, faceIndex, capture.resolve(faceFileName(faceIndex)));
                    } catch (Throwable t) {
                        firstError.compareAndSet(null, t);
                    }
                }, Util.ioPool());
            }
            try {
                writeFacePng(rawPixels, faceSize, 0, capture.resolve(faceFileName(0)));
            } catch (Throwable t) {
                firstError.compareAndSet(null, t);
            }
        } finally {
            // always wait for every worker before returning so rawPixels cannot be freed early
            for (CompletableFuture<?> task : tasks) {
                if (task != null) {
                    task.join();
                }
            }
        }

        Throwable error = firstError.get();
        if (error != null) {
            if (error instanceof IOException io) {
                throw io;
            }
            if (error instanceof RuntimeException re) {
                throw re;
            }
            if (error instanceof Error err) {
                throw err;
            }
            throw new IOException("Failed to encode panorama face", error);
        }
    }

    private static void writeFacePng(ByteBuffer rawPixels, int faceSize, int faceIndex, Path output) throws IOException {
        IntBuffer src = rawPixels.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        try (NativeImage face = new NativeImage(faceSize, faceSize, false)) {
            IntBuffer dst = pixels(face).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
            int faceBase = faceIndex * faceSize * faceSize;
            // fused vertical flip (bottom-up GPU readback -> top-down PNG) + opaque alpha (0xFF)
            for (int y = 0; y < faceSize; y++) {
                int srcRow = faceBase + (faceSize - 1 - y) * faceSize;
                int dstRow = y * faceSize;
                for (int x = 0; x < faceSize; x++) {
                    dst.put(dstRow + x, src.get(srcRow + x) | 0xFF000000);
                }
            }
            face.writeToFile(output);
        }
    }

    static void cleanAbandonedCaptures(Path root) {
        if (!Files.isDirectory(root)) {
            return;
        }
        try (FileChannel channel = openSaveLock(root); FileLock lock = channel.tryLock()) {
            if (lock == null) {
                return;
            }
            // only captures using this lock leave pending markers
            try (DirectoryStream<Path> markers = Files.newDirectoryStream(root, "." + CAPTURE_PREFIX + "*" + PENDING_SUFFIX)) {
                for (Path marker : markers) {
                    String filename = marker.getFileName().toString();
                    String name = filename.substring(1, filename.length() - PENDING_SUFFIX.length());
                    if (CAPTURE_NAME.matcher(name).matches()) {
                        Path capture = root.resolve(name);
                        deleteCapture(capture, PanoramaCapture.FACE_COUNT);
                        if (Files.notExists(capture, LinkOption.NOFOLLOW_LINKS)) {
                            deletePath(marker);
                        }
                    }
                }
            }
        } catch (OverlappingFileLockException e) {
            // another writer in this process owns the lock
        } catch (IOException | RuntimeException e) {
            ModLogger.warn("Failed to clean up abandoned panorama captures", e);
        }
    }

    static Path readPublishedDirectory(Path root) {
        try {
            String name = Files.readString(root.resolve(CURRENT_FILE));
            if (CAPTURE_NAME.matcher(name).matches()) {
                Path capture = root.resolve(name);
                if (Files.isDirectory(capture, LinkOption.NOFOLLOW_LINKS)) {
                    return capture;
                }
            }
            ModLogger.error("Invalid saved panorama reference in {}", root.resolve(CURRENT_FILE));
        } catch (NoSuchFileException e) {
            // older saves store their faces directly in the panorama directory
        } catch (IOException e) {
            ModLogger.error("Failed to read saved panorama reference", e);
        }
        return null;
    }

    static void migrateLegacyDirectory(Path legacyRoot, Path newRoot) {
        if (legacyRoot == null
            || legacyRoot.toAbsolutePath().normalize().equals(newRoot.toAbsolutePath().normalize())
            || !Files.isDirectory(legacyRoot, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        cleanAbandonedCaptures(legacyRoot);
        boolean migrated = false;
        try (FileChannel legacyChannel = openSaveLock(legacyRoot); FileLock legacyLock = legacyChannel.tryLock()) {
            if (legacyLock == null) {
                return;
            }
            Path legacyPublished = readPublishedDirectory(legacyRoot);
            if (readPublishedDirectory(newRoot) == null) {
                Path source = legacyPublished != null ? legacyPublished : (hasLooseLegacyFaces(legacyRoot) ? legacyRoot : null);
                if (source != null) {
                    copyCaptureToRoot(source, newRoot);
                }
            }
            if (legacyPublished != null) {
                deleteCapture(legacyPublished, PanoramaCapture.FACE_COUNT);
            }
            deletePath(legacyRoot.resolve(CURRENT_FILE));
            deleteCaptureFiles(legacyRoot, PanoramaCapture.FACE_COUNT);
            migrated = true;
        } catch (OverlappingFileLockException e) {
            return;
        } catch (IOException | RuntimeException e) {
            ModLogger.warn("Failed to migrate legacy panorama directory", e);
            return;
        }
        if (migrated) {
            deletePath(legacyRoot.resolve(LOCK_FILE));
            if (deleteIfEmpty(legacyRoot) && legacyRoot.equals(legacyPanoramaDirectory())) {
                deleteIfEmpty(legacyRoot.getParent());
            }
        }
    }

    private static void copyCaptureToRoot(Path sourceDir, Path newRoot) throws IOException {
        Files.createDirectories(newRoot);
        try (FileChannel newChannel = openSaveLock(newRoot); FileLock newLock = newChannel.lock()) {
            if (readPublishedDirectory(newRoot) != null) {
                return;
            }
            String sourceName = sourceDir.getFileName() != null ? sourceDir.getFileName().toString() : "";
            String preferredName = CAPTURE_NAME.matcher(sourceName).matches() ? sourceName : null;
            publish(newRoot, preferredName, capture -> copyCaptureFiles(sourceDir, capture, PanoramaCapture.FACE_COUNT));
        }
    }

    private static boolean deleteIfEmpty(Path dir) {
        try {
            return dir != null && Files.deleteIfExists(dir);
        } catch (IOException ignored) {
            return false;
        }
    }

    private static boolean hasLooseLegacyFaces(Path dir) {
        for (int i = 0; i < PanoramaCapture.FACE_COUNT; i++) {
            if (!Files.isRegularFile(dir.resolve(faceFileName(i)))) {
                return false;
            }
        }
        return true;
    }

    private static void copyCaptureFiles(Path sourceDir, Path targetDir, int faceCount) throws IOException {
        for (int i = 0; i < faceCount; i++) {
            Path srcFace = sourceDir.resolve(faceFileName(i));
            if (Files.isRegularFile(srcFace)) {
                Files.copy(srcFace, targetDir.resolve(faceFileName(i)), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        Path srcView = sourceDir.resolve(VIEW_FILE);
        if (Files.isRegularFile(srcView)) {
            Files.copy(srcView, targetDir.resolve(VIEW_FILE), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteCapture(Path capture, int faceCount) {
        if (Files.isDirectory(capture, LinkOption.NOFOLLOW_LINKS)) {
            deleteCaptureFiles(capture, faceCount);
            deletePath(capture);
        }
    }

    private static void deleteCaptureFiles(Path dir, int faceCount) {
        for (int i = 0; i < faceCount; i++) {
            deletePath(dir.resolve(faceFileName(i)));
        }
        deletePath(dir.resolve(VIEW_FILE));
    }

    private static void deletePath(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            ModLogger.warn("Failed to remove old panorama file {}", path, e);
        }
    }

    static Path panoramaDirectory() {
        return Services.PLATFORM.getGameDir().resolve("immersivepanoramas");
    }

    static Path legacyPanoramaDirectory() {
        return Services.PLATFORM.getConfigDir().resolve("immersivepanoramas").resolve("panorama");
    }

    static String faceFileName(int face) {
        return "panorama_" + face + ".png";
    }

    static ByteBuffer pixels(NativeImage face) {
        long pointer;
        if ((Object) face instanceof NativeImageAccessor accessor) {
            pointer = accessor.getPixelsPointer();
        } else {
            // unit tests run without mixin applied
            try {
                Field pixelsField = NativeImage.class.getDeclaredField("pixels");
                pixelsField.setAccessible(true);
                pointer = pixelsField.getLong(face);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Failed to access NativeImage pixels pointer", e);
            }
        }
        return MemoryUtil.memByteBuffer(pointer, face.getWidth() * face.getHeight() * Integer.BYTES);
    }

    static final class DecodedPanorama implements AutoCloseable {
        private final ByteBuffer packedPixels;
        private final int faceSize;
        private final CapturedView view;
        private final AtomicBoolean closed = new AtomicBoolean();

        private DecodedPanorama(ByteBuffer packedPixels, int faceSize, CapturedView view) {
            this.packedPixels = packedPixels;
            this.faceSize = faceSize;
            this.view = view;
        }

        ByteBuffer packedPixels() {
            return packedPixels;
        }

        int faceSize() {
            return faceSize;
        }

        CapturedView view() {
            return view;
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                MemoryUtil.memFree(packedPixels);
            }
        }
    }

    private record SavedCapture(ByteBuffer rawPixels, int faceSize, CapturedView view) {}
}
