package xyz.ersi.immersivepanoramas.platform;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class TestPlatformHelper implements IPlatformHelper {
    private static volatile Path configDir;
    private static volatile Path gameDir;
    private static final Set<String> LOADED_MODS = ConcurrentHashMap.newKeySet();

    public static void setConfigDir(Path dir) {
        configDir = dir;
    }

    public static void setGameDir(Path dir) {
        gameDir = dir;
    }

    public static void setModLoaded(String modId, boolean loaded) {
        if (loaded) {
            LOADED_MODS.add(modId);
        } else {
            LOADED_MODS.remove(modId);
        }
    }

    public static void reset() {
        LOADED_MODS.clear();
    }

    @Override
    public Path getConfigDir() {
        Path dir = configDir;
        if (dir == null) {
            dir = createTempDir("immersivepanoramas-test-config");
            configDir = dir;
        }
        return dir;
    }

    @Override
    public Path getGameDir() {
        Path dir = gameDir;
        if (dir == null) {
            dir = createTempDir("immersivepanoramas-test-game");
            gameDir = dir;
        }
        return dir;
    }

    private static Path createTempDir(String prefix) {
        try {
            Path dir = Files.createTempDirectory(prefix);
            dir.toFile().deleteOnExit();
            return dir;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public boolean isDevelopmentEnvironment() {
        return true;
    }

    @Override
    public boolean isModLoaded(String modId) {
        return LOADED_MODS.contains(modId);
    }
}
