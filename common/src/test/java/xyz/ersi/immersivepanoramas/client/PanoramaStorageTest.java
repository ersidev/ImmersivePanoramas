package xyz.ersi.immersivepanoramas.client;

import com.mojang.blaze3d.platform.NativeImage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.system.MemoryUtil;
import xyz.ersi.immersivepanoramas.client.CustomPanoramaManager.CapturedView;
import xyz.ersi.immersivepanoramas.client.PanoramaStorage.DecodedPanorama;
import xyz.ersi.immersivepanoramas.platform.TestPlatformHelper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PanoramaStorageTest {

    @TempDir
    Path root;

    @TempDir
    Path legacyRoot;

    @Test
    void saveAndLoadRoundTripVerifiesFlipOpaqueAlphaCleanupAndView() throws IOException {
        int faceSize = 4;
        ByteBuffer rawPixels = buildTestPixels(faceSize, 0x00102030);
        try {
            CapturedView view1 = new CapturedView("world:one|minecraft:overworld", 123.5F, -15.25F, 80.0F);
            PanoramaStorage.writeCapture(root, rawPixels, faceSize, view1);

            Path firstDir = PanoramaStorage.readPublishedDirectory(root);
            assertNotNull(firstDir);
            assertTrue(Files.isDirectory(firstDir));
            assertEquals(view1, PanoramaStorage.readView(firstDir));

            // verify vertical flip and opaque alpha in written PNG
            try (InputStream in = Files.newInputStream(firstDir.resolve(PanoramaStorage.faceFileName(0)));
                 NativeImage png = NativeImage.read(in)) {
                assertEquals(faceSize, png.getWidth());
                assertEquals(faceSize, png.getHeight());
                // bottom-up row 0 in rawPixels had alpha=0; top-down PNG row (faceSize - 1) must have alpha=0xFF
                int topRowFirst = png.getPixelRGBA(0, 0);
                int bottomRowFirst = png.getPixelRGBA(0, faceSize - 1);
                assertEquals(0xFF000000, topRowFirst & 0xFF000000);
                assertEquals(0xFF000000, bottomRowFirst & 0xFF000000);
                assertNotEquals(topRowFirst, bottomRowFirst);
            }

            try (DecodedPanorama decoded = PanoramaStorage.loadDecoded(root, legacyRoot)) {
                assertNotNull(decoded);
                assertEquals(faceSize, decoded.faceSize());
                assertEquals(view1, decoded.view());
                assertEquals(faceSize * faceSize * Integer.BYTES * PanoramaCapture.FACE_COUNT, decoded.packedPixels().capacity());
            }

            // second save replaces current and deletes the first capture directory
            CapturedView view2 = new CapturedView("server:play.example.com|minecraft:the_end", -45.0F, 30.0F, 90.0F);
            PanoramaStorage.writeCapture(root, rawPixels, faceSize, view2);
            Path secondDir = PanoramaStorage.readPublishedDirectory(root);
            assertNotNull(secondDir);
            assertNotEquals(firstDir, secondDir);
            assertFalse(Files.exists(firstDir));
            assertEquals(view2, PanoramaStorage.readView(secondDir));
        } finally {
            MemoryUtil.memFree(rawPixels);
        }
    }

    @Test
    void publishCaptureRemovesLooseLegacyRootFiles() throws IOException {
        for (int i = 0; i < PanoramaCapture.FACE_COUNT; i++) {
            Files.writeString(root.resolve(PanoramaStorage.faceFileName(i)), "legacy");
        }
        Files.writeString(root.resolve("view.json"), "{}");

        ByteBuffer rawPixels = buildTestPixels(2, 0x00445566);
        try {
            PanoramaStorage.writeCapture(root, rawPixels, 2, new CapturedView("world:test", 0.0F, 0.0F, 85.0F));
        } finally {
            MemoryUtil.memFree(rawPixels);
        }

        for (int i = 0; i < PanoramaCapture.FACE_COUNT; i++) {
            assertFalse(Files.exists(root.resolve(PanoramaStorage.faceFileName(i))));
        }
        assertFalse(Files.exists(root.resolve("view.json")));
        assertNotNull(PanoramaStorage.readPublishedDirectory(root));
    }

    @Test
    void loadDecodedDoesNotFallBackToLooseRootFilesWhenCurrentPointerExists() throws IOException {
        // valid PNGs directly in root (old format) alongside a broken current pointer
        writeValidPngFaces(root, 2);
        String brokenCapture = "capture-" + UUID.randomUUID();
        Path brokenDir = root.resolve(brokenCapture);
        Files.createDirectory(brokenDir);
        Files.writeString(root.resolve("current"), brokenCapture);

        assertNull(PanoramaStorage.loadDecoded(root, legacyRoot));
    }

    @Test
    void migrateLegacyDirectoryMovesPublishedAndLooseSavesAndKeepsNewerSaves() throws IOException {
        // published capture in legacyRoot, empty newRoot
        Path legacyA = Files.createTempDirectory("legacy-a");
        Path newA = Files.createTempDirectory("new-a");
        String capName = "capture-" + UUID.randomUUID();
        Path legacyCap = legacyA.resolve(capName);
        Files.createDirectory(legacyCap);
        writeValidPngFaces(legacyCap, 2);
        Files.writeString(legacyCap.resolve("view.json"), "{\"worldKey\":\"world:a\",\"yaw\":12.0,\"pitch\":5.0,\"fov\":85.0}");
        Files.writeString(legacyA.resolve("current"), capName);

        try (DecodedPanorama decoded = PanoramaStorage.loadDecoded(newA, legacyA)) {
            assertNotNull(decoded);
            assertEquals("world:a", decoded.view().worldKey());
        }
        assertNotNull(PanoramaStorage.readPublishedDirectory(newA));
        assertFalse(Files.exists(legacyA));

        // loose legacy faces in legacyRoot, empty newRoot
        Path legacyB = Files.createTempDirectory("legacy-b");
        Path newB = Files.createTempDirectory("new-b");
        writeValidPngFaces(legacyB, 2);
        Files.writeString(legacyB.resolve("view.json"), "{\"worldKey\":\"world:b\",\"yaw\":22.0,\"pitch\":-5.0,\"fov\":70.0}");

        try (DecodedPanorama decoded = PanoramaStorage.loadDecoded(newB, legacyB)) {
            assertNotNull(decoded);
            assertEquals("world:b", decoded.view().worldKey());
        }
        assertNotNull(PanoramaStorage.readPublishedDirectory(newB));
        assertFalse(Files.exists(legacyB));

        // both legacyRoot and newRoot have published captures -> keeps newRoot, cleans legacyRoot
        Path legacyC = Files.createTempDirectory("legacy-c");
        Path newC = Files.createTempDirectory("new-c");
        String oldCapName = "capture-" + UUID.randomUUID();
        Files.createDirectory(legacyC.resolve(oldCapName));
        writeValidPngFaces(legacyC.resolve(oldCapName), 2);
        Files.writeString(legacyC.resolve("current"), oldCapName);

        String newCapName = "capture-" + UUID.randomUUID();
        Files.createDirectory(newC.resolve(newCapName));
        writeValidPngFaces(newC.resolve(newCapName), 4);
        Files.writeString(newC.resolve(newCapName).resolve("view.json"),
            "{\"worldKey\":\"world:new\",\"yaw\":0.0,\"pitch\":0.0,\"fov\":85.0}");
        Files.writeString(newC.resolve("current"), newCapName);

        try (DecodedPanorama decoded = PanoramaStorage.loadDecoded(newC, legacyC)) {
            assertNotNull(decoded);
            assertEquals(4, decoded.faceSize());
            assertEquals("world:new", decoded.view().worldKey());
        }
        assertFalse(Files.exists(legacyC));
    }

    @Test
    void directoriesResolveToFlattenedGameAndLegacyConfigPathsAndCleanupParentFolder(
            @TempDir Path configDir, @TempDir Path gameDir) throws IOException {
        TestPlatformHelper.setConfigDir(configDir);
        TestPlatformHelper.setGameDir(gameDir);

        assertEquals(gameDir.resolve("immersivepanoramas"), PanoramaStorage.panoramaDirectory());
        assertEquals(configDir.resolve("immersivepanoramas").resolve("panorama"), PanoramaStorage.legacyPanoramaDirectory());

        Path legacy = PanoramaStorage.legacyPanoramaDirectory();
        Files.createDirectories(legacy);
        writeValidPngFaces(legacy, 2);

        try (DecodedPanorama decoded = PanoramaStorage.loadDecoded()) {
            assertNotNull(decoded);
            assertEquals(2, decoded.faceSize());
        }
        assertNotNull(PanoramaStorage.readPublishedDirectory(PanoramaStorage.panoramaDirectory()));
        assertFalse(Files.exists(legacy));
        assertFalse(Files.exists(configDir.resolve("immersivepanoramas")));
    }

    @Test
    void cleanAbandonedCapturesSkipsCleanupWhenSaveLockIsHeld() throws IOException {
        String pendingName = "capture-" + UUID.randomUUID();
        Path pendingDir = root.resolve(pendingName);
        Path pendingMarker = root.resolve("." + pendingName + ".pending");
        Files.createDirectory(pendingDir);
        Files.writeString(pendingDir.resolve("panorama_0.png"), "in-progress");
        Files.writeString(pendingMarker, pendingName);

        try (FileChannel ch = FileChannel.open(root.resolve(".capture.lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             FileLock ignored = ch.lock()) {
            PanoramaStorage.cleanAbandonedCaptures(root);
            assertTrue(Files.exists(pendingDir));
            assertTrue(Files.exists(pendingMarker));
        }

        PanoramaStorage.cleanAbandonedCaptures(root);
        assertFalse(Files.exists(pendingDir));
        assertFalse(Files.exists(pendingMarker));
    }

    @Test
    void cleanAbandonedCapturesRemovesPendingWhileKeepingPublished() throws IOException {
        String publishedName = "capture-" + UUID.randomUUID();
        Path publishedDir = root.resolve(publishedName);
        Files.createDirectory(publishedDir);
        Files.writeString(publishedDir.resolve("panorama_0.png"), "ok");
        Files.writeString(root.resolve("current"), publishedName);

        String abandonedName = "capture-" + UUID.randomUUID();
        Path abandonedDir = root.resolve(abandonedName);
        Path abandonedMarker = root.resolve("." + abandonedName + ".pending");
        Files.createDirectory(abandonedDir);
        Files.writeString(abandonedDir.resolve("panorama_0.png"), "partial");
        Files.writeString(abandonedDir.resolve("view.json"), "{}");
        Files.writeString(abandonedMarker, abandonedName);

        PanoramaStorage.cleanAbandonedCaptures(root);

        assertFalse(Files.exists(abandonedDir));
        assertFalse(Files.exists(abandonedMarker));
        assertTrue(Files.isDirectory(publishedDir));
        assertEquals(publishedDir, PanoramaStorage.readPublishedDirectory(root));
    }

    @Test
    void readPublishedDirectoryRejectsMalformedOrTraversalTargets() throws IOException {
        Path current = root.resolve("current");
        Files.writeString(current, "../outside");
        assertNull(PanoramaStorage.readPublishedDirectory(root));

        Files.writeString(current, "capture-not-a-uuid");
        assertNull(PanoramaStorage.readPublishedDirectory(root));

        // valid UUID format whose directory does not exist
        Files.writeString(current, "capture-" + UUID.randomUUID());
        assertNull(PanoramaStorage.readPublishedDirectory(root));
    }

    @Test
    void readViewValidatesPitchAndFiniteFields() throws IOException {
        // missing view.json -> null without throwing
        assertNull(PanoramaStorage.readView(root));

        Path viewFile = root.resolve("view.json");
        Files.writeString(viewFile, "{\"worldKey\":\"world:test\",\"yaw\":45.5,\"pitch\":-22.0,\"fov\":85.0}");
        CapturedView valid = PanoramaStorage.readView(root);
        assertNotNull(valid);
        assertEquals("world:test", valid.worldKey());
        assertEquals(45.5F, valid.yaw());
        assertEquals(-22.0F, valid.pitch());
        assertEquals(85.0F, valid.fov());
        assertNull(valid.tiltQuaternion());

        Files.writeString(viewFile, "{\"worldKey\":\"world:test\",\"yaw\":0.0,\"pitch\":95.0,\"fov\":85.0}");
        assertNull(PanoramaStorage.readView(root));

        Files.writeString(viewFile, "{\"worldKey\":\"world:test\",\"yaw\":0.0,\"pitch\":-95.0,\"fov\":85.0}");
        assertNull(PanoramaStorage.readView(root));

        Files.writeString(viewFile, "{not valid json");
        assertNull(PanoramaStorage.readView(root));
    }

    @Test
    void saveAndLoadRoundTripPreservesCameraTilt() throws IOException {
        int faceSize = 4;
        ByteBuffer rawPixels = buildTestPixels(faceSize, 0x00102030);
        try {
            CapturedView tilted = new CapturedView("world:tilted|minecraft:overworld", 90.0F, 12.0F, 85.0F, 0.02F, -0.01F, 0.08F, 0.9965F);
            PanoramaStorage.writeCapture(root, rawPixels, faceSize, tilted);

            Path publishedDir = PanoramaStorage.readPublishedDirectory(root);
            assertNotNull(publishedDir);
            CapturedView loaded = PanoramaStorage.readView(publishedDir);
            assertNotNull(loaded);
            assertNotNull(loaded.tiltQuaternion());
            assertEquals(0.08F, loaded.tiltQuaternion().z, 1.0E-4F);
        } finally {
            MemoryUtil.memFree(rawPixels);
        }
    }

    private static ByteBuffer buildTestPixels(int faceSize, int baseRgb) {
        int faceInts = faceSize * faceSize;
        ByteBuffer raw = MemoryUtil.memAlloc(faceInts * Integer.BYTES * PanoramaCapture.FACE_COUNT);
        IntBuffer ints = raw.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        for (int face = 0; face < PanoramaCapture.FACE_COUNT; face++) {
            for (int y = 0; y < faceSize; y++) {
                for (int x = 0; x < faceSize; x++) {
                    // leave top byte 0 to verify opaque alpha injection
                    int pixel = (baseRgb + face * 0x010101 + y * 16 + x) & 0x00FFFFFF;
                    ints.put(face * faceInts + y * faceSize + x, pixel);
                }
            }
        }
        return raw;
    }

    private static void writeValidPngFaces(Path dir, int faceSize) throws IOException {
        for (int i = 0; i < PanoramaCapture.FACE_COUNT; i++) {
            try (NativeImage img = new NativeImage(faceSize, faceSize, false)) {
                img.fillRect(0, 0, faceSize, faceSize, 0xFF112233 + i);
                img.writeToFile(dir.resolve(PanoramaStorage.faceFileName(i)));
            }
        }
    }
}
