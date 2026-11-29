package xyz.ersi.immersivepanoramas.client.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.annotations.SerializedName;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.world.level.storage.LevelResource;
import xyz.ersi.immersivepanoramas.client.ModLogger;
import xyz.ersi.immersivepanoramas.platform.Services;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public class ModConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Map<String, String> CONFLICTING_MODS = Map.of(
        "showmyworld", "Show My World"
    );
    private static final String CONFLICTING_MOD_NAME = findConflictingMod();
    private static volatile ModConfig instance;

    public boolean enabled = true;
    public boolean alignPlayerRotation = true;
    public boolean enableSingleplayer = true;
    public boolean enableMultiplayer = true;
    public CaptureResolution captureResolution = CaptureResolution.AUTO;
    public FilterMode filterMode = FilterMode.BLOCK_LIST;
    public Set<String> filteredWorlds = new LinkedHashSet<>();
    public Set<String> filteredServers = new LinkedHashSet<>();

    public enum CaptureResolution {
        AUTO(0),
        STANDARD(1024),
        HIGH(1536),
        ULTRA(2048);

        private final int faceSize;

        CaptureResolution(int faceSize) {
            this.faceSize = faceSize;
        }

        public int getFaceSize() {
            return faceSize;
        }
    }

    public enum FilterMode {
        @SerializedName(value = "BLOCK_LIST", alternate = {"DENY_LIST", "ALLOW_ALL"})
        BLOCK_LIST("immersivepanoramas.config.mode.block_list"),
        @SerializedName("ALLOW_LIST")
        ALLOW_LIST("immersivepanoramas.config.mode.allow_list");

        private final String translationKey;

        FilterMode(String translationKey) {
            this.translationKey = translationKey;
        }

        public String getTranslationKey() {
            return translationKey;
        }
    }

    public static ModConfig getInstance() {
        ModConfig current = instance;
        if (current == null) {
            synchronized (ModConfig.class) {
                current = instance;
                if (current == null) {
                    current = new ModConfig();
                    current.load();
                    instance = current;
                }
            }
        }
        return current;
    }

    public static Path getConfigPath() {
        return Services.PLATFORM.getConfigDir().resolve("immersivepanoramas.json");
    }

    static Path getLegacyConfigPath() {
        return Services.PLATFORM.getConfigDir().resolve("immersivepanoramas").resolve("config.json");
    }

    public synchronized void load() {
        Path path = getConfigPath();
        migrateLegacyConfig(getLegacyConfigPath(), path);
        if (!Files.exists(path)) {
            save();
            return;
        }

        try (Reader reader = Files.newBufferedReader(path)) {
            ModConfig loaded = GSON.fromJson(reader, ModConfig.class);
            if (loaded != null) {
                this.enabled = loaded.enabled;
                this.alignPlayerRotation = loaded.alignPlayerRotation;
                this.enableSingleplayer = loaded.enableSingleplayer;
                this.enableMultiplayer = loaded.enableMultiplayer;
                this.captureResolution = loaded.captureResolution != null ? loaded.captureResolution : CaptureResolution.AUTO;
                this.filterMode = loaded.filterMode != null ? loaded.filterMode : FilterMode.BLOCK_LIST;
                this.filteredWorlds = loaded.filteredWorlds != null ? loaded.filteredWorlds : new LinkedHashSet<>();
                this.filteredServers = loaded.filteredServers != null ? loaded.filteredServers : new LinkedHashSet<>();
                return;
            }
            ModLogger.error("ImmersivePanoramas config file {} was empty or invalid; keeping defaults in memory", path);
            backupBrokenConfig(path);
        } catch (JsonParseException e) {
            ModLogger.error("Failed to parse ImmersivePanoramas config; keeping defaults in memory", e);
            backupBrokenConfig(path);
        } catch (Exception e) {
            ModLogger.error("Failed to load ImmersivePanoramas config", e);
        }
    }

    private static void migrateLegacyConfig(Path legacyPath, Path targetPath) {
        if (!Files.isRegularFile(legacyPath)) {
            return;
        }
        try {
            if (!Files.exists(targetPath)) {
                Files.createDirectories(targetPath.getParent());
                try {
                    Files.move(legacyPath, targetPath, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(legacyPath, targetPath);
                }
            }
        } catch (IOException e) {
            ModLogger.warn("Failed to migrate legacy config from {}", legacyPath, e);
            return;
        }
        try {
            Files.deleteIfExists(legacyPath.getParent());
        } catch (IOException ignored) {
            // keep directory if non-empty
        }
    }

    private static void backupBrokenConfig(Path path) {
        try {
            Files.copy(path, path.resolveSibling("immersivepanoramas.json.bak"), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            ModLogger.warn("Failed to back up broken config file {}", path, e);
        }
    }

    public synchronized void save() {
        Path path = getConfigPath();
        Path tempPath = path.resolveSibling(".immersivepanoramas.json.tmp");
        try {
            Files.createDirectories(path.getParent());
            try (Writer writer = Files.newBufferedWriter(tempPath)) {
                GSON.toJson(this, writer);
            }
            try {
                Files.move(tempPath, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tempPath, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            ModLogger.error("Failed to save ImmersivePanoramas config", e);
        } finally {
            try {
                Files.deleteIfExists(tempPath);
            } catch (IOException ignored) {
            }
        }
    }

    public boolean containsWorld(String identifier) {
        return identifier != null && !identifier.isEmpty() && filteredWorlds.contains(identifier);
    }

    public void setWorldFiltered(String identifier, boolean filtered) {
        if (identifier == null || identifier.isEmpty()) {
            return;
        }
        if (filtered) {
            filteredWorlds.add(identifier);
        } else {
            filteredWorlds.remove(identifier);
        }
    }

    public boolean containsServer(String identifier) {
        if (identifier == null) {
            return false;
        }
        String trimmed = identifier.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        for (String entry : filteredServers) {
            if (entry != null && trimmed.equalsIgnoreCase(entry.trim())) {
                return true;
            }
        }
        return false;
    }

    public void setServerFiltered(String identifier, boolean filtered) {
        if (identifier == null) {
            return;
        }
        String trimmed = identifier.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        filteredServers.removeIf(entry -> entry != null && trimmed.equalsIgnoreCase(entry.trim()));
        if (filtered) {
            filteredServers.add(trimmed);
        }
    }

    static String findConflictingMod() {
        for (Map.Entry<String, String> entry : CONFLICTING_MODS.entrySet()) {
            if (Services.PLATFORM.isModLoaded(entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }

    public static String getConflictingModName() {
        return CONFLICTING_MOD_NAME;
    }

    public static boolean isDisabledByConflict() {
        return CONFLICTING_MOD_NAME != null;
    }

    public boolean isEffectivelyEnabled() {
        return !isDisabledByConflict() && this.enabled;
    }

    public boolean isAllowed(Minecraft client) {
        if (!isEffectivelyEnabled()) {
            return false;
        }

        IntegratedServer singleplayerServer = client.getSingleplayerServer();
        if (singleplayerServer != null) {
            if (!isStandardSingleplayerServer(singleplayerServer.getClass())) {
                return false;
            }
            String levelName = null;
            String levelId = null;
            if (singleplayerServer.getWorldData() != null) {
                levelName = singleplayerServer.getWorldData().getLevelName();
            }
            try {
                Path rootPath = singleplayerServer.getWorldPath(LevelResource.ROOT).normalize();
                if (rootPath != null && rootPath.getFileName() != null) {
                    levelId = rootPath.getFileName().toString();
                }
            } catch (Exception ignored) {
            }
            return isSessionAllowed(singleplayerServer.getClass(), levelId, levelName, false, null, null);
        }

        ServerData serverData = client.getCurrentServer();
        if (serverData != null) {
            return isSessionAllowed(null, null, null, true, serverData.ip, serverData.name);
        }

        return isSessionAllowed(null, null, null, false, null, null);
    }

    static boolean isStandardSingleplayerServer(Class<?> serverClass) {
        return serverClass == IntegratedServer.class;
    }

    boolean isSessionAllowed(
        Class<?> singleplayerServerClass,
        String levelId,
        String levelName,
        boolean hasServerData,
        String serverIp,
        String serverName
    ) {
        if (!isEffectivelyEnabled()) {
            return false;
        }
        if (singleplayerServerClass != null) {
            return isStandardSingleplayerServer(singleplayerServerClass) && isWorldAllowed(levelId, levelName);
        }
        if (hasServerData) {
            return isServerAllowed(serverIp, serverName);
        }
        return false;
    }

    boolean isWorldAllowed(String levelId, String levelName) {
        if (!isEffectivelyEnabled() || !enableSingleplayer) {
            return false;
        }
        boolean matched = containsWorld(levelId) || containsWorld(levelName);
        return filterMode == FilterMode.BLOCK_LIST ? !matched : matched;
    }

    boolean isServerAllowed(String serverIp, String serverName) {
        if (!isEffectivelyEnabled() || !enableMultiplayer) {
            return false;
        }
        boolean matched = containsServer(serverIp) || containsServer(serverName);
        return filterMode == FilterMode.BLOCK_LIST ? !matched : matched;
    }
}
