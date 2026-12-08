package xyz.ersi.immersivepanoramas.client.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.annotations.SerializedName;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.storage.LevelResource;
import xyz.ersi.immersivepanoramas.client.ModLogger;
import xyz.ersi.immersivepanoramas.platform.Services;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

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
            JsonElement root = JsonParser.parseReader(reader);
            if (root == null || !root.isJsonObject()) {
                ModLogger.error("ImmersivePanoramas config file {} was empty or invalid; keeping defaults in memory", path);
                backupBrokenConfig(path);
                return;
            }
            JsonObject jsonObject = root.getAsJsonObject();
            ModConfig loaded = GSON.fromJson(jsonObject, ModConfig.class);
            if (loaded != null) {
                this.enabled = loaded.enabled;
                this.alignPlayerRotation = loaded.alignPlayerRotation;
                this.enableSingleplayer = loaded.enableSingleplayer;
                this.enableMultiplayer = loaded.enableMultiplayer;
                this.captureResolution = loaded.captureResolution != null ? loaded.captureResolution : CaptureResolution.AUTO;
                this.filterMode = loaded.filterMode != null ? loaded.filterMode : FilterMode.BLOCK_LIST;
                this.filteredWorlds = loaded.filteredWorlds != null ? loaded.filteredWorlds : new LinkedHashSet<>();
                this.filteredServers = loaded.filteredServers != null ? loaded.filteredServers : new LinkedHashSet<>();
                if (!jsonObject.has("filteredServers")) {
                    migrateLegacyFilters();
                    save();
                }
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

    private void migrateLegacyFilters() {
        if (this.filteredWorlds.isEmpty()) {
            return;
        }

        Path gameDir = Services.PLATFORM.getGameDir();
        Set<String> exactWorlds = new HashSet<>();
        Map<String, String> knownWorlds = loadKnownWorldFolders(gameDir, exactWorlds);
        Set<String> knownServers = loadKnownServerIdentifiers(gameDir);

        Set<String> migratedWorlds = new LinkedHashSet<>();
        for (String entry : this.filteredWorlds) {
            if (entry == null || entry.isEmpty()) {
                continue;
            }
            String trimmed = entry.trim();
            String lowerEntry = entry.toLowerCase(Locale.ROOT);
            String lowerTrimmed = trimmed.toLowerCase(Locale.ROOT);

            String matchedWorld = knownWorlds.get(lowerEntry);
            boolean isKnownWorld = matchedWorld != null;
            boolean isKnownServer = !trimmed.isEmpty() && knownServers.contains(lowerTrimmed);
            String resolvedWorld = exactWorlds.contains(entry) ? entry : matchedWorld;

            if (isKnownWorld && isKnownServer) {
                migratedWorlds.add(resolvedWorld);
                setServerFiltered(trimmed, true);
            } else if (isKnownServer) {
                setServerFiltered(trimmed, true);
            } else if (isKnownWorld) {
                migratedWorlds.add(resolvedWorld);
            } else if (!trimmed.isEmpty() && looksLikeServerAddress(trimmed)) {
                setServerFiltered(trimmed, true);
            } else {
                migratedWorlds.add(entry);
            }
        }
        this.filteredWorlds = migratedWorlds;
    }

    private static Map<String, String> loadKnownWorldFolders(Path gameDir, Set<String> exactWorlds) {
        Map<String, String> worlds = new HashMap<>();
        if (gameDir == null) {
            return worlds;
        }
        Path savesDir = gameDir.resolve("saves");
        if (!Files.isDirectory(savesDir)) {
            return worlds;
        }
        try (Stream<Path> stream = Files.list(savesDir)) {
            stream.filter(Files::isDirectory).forEach(dir -> {
                Path fileName = dir.getFileName();
                if (fileName != null) {
                    String name = fileName.toString();
                    exactWorlds.add(name);
                    worlds.putIfAbsent(name.toLowerCase(Locale.ROOT), name);
                }
            });
        } catch (IOException e) {
            ModLogger.warn("Failed to scan saves directory during legacy config migration", e);
        }
        return worlds;
    }

    private static Set<String> loadKnownServerIdentifiers(Path gameDir) {
        Set<String> servers = new HashSet<>();
        if (gameDir == null) {
            return servers;
        }
        Path serversDat = gameDir.resolve("servers.dat");
        if (!Files.isRegularFile(serversDat)) {
            return servers;
        }
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(serversDat)))) {
            CompoundTag root = NbtIo.read(in);
            if (root == null) {
                return servers;
            }
            ListTag list = root.getList("servers", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag serverTag = list.getCompound(i);
                String ip = serverTag.getString("ip").trim();
                if (!ip.isEmpty()) {
                    servers.add(ip.toLowerCase(Locale.ROOT));
                }
                String name = serverTag.getString("name").trim();
                if (!name.isEmpty()) {
                    servers.add(name.toLowerCase(Locale.ROOT));
                }
            }
        } catch (Exception e) {
            ModLogger.warn("Failed to read servers.dat during legacy config migration", e);
        }
        return servers;
    }

    static boolean looksLikeServerAddress(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            if (Character.isWhitespace(value.charAt(i))) {
                return false;
            }
        }

        // bracketed ipv6 with optional port
        if (value.startsWith("[")) {
            int closeBracket = value.indexOf(']');
            if (closeBracket <= 1) {
                return false;
            }
            String ipv6 = value.substring(1, closeBracket);
            if (!isIpv6Literal(ipv6)) {
                return false;
            }
            if (closeBracket == value.length() - 1) {
                return true;
            }
            return value.charAt(closeBracket + 1) == ':' && isValidPort(value.substring(closeBracket + 2));
        }

        // bare ipv6 contains multiple colons
        int firstColon = value.indexOf(':');
        int lastColon = value.lastIndexOf(':');
        if (firstColon != lastColon) {
            return isIpv6Literal(value);
        }

        String host = value;
        boolean hasPort = false;
        if (firstColon >= 0) {
            host = value.substring(0, firstColon);
            String portPart = value.substring(firstColon + 1);
            if (!isValidPort(portPart)) {
                return false;
            }
            hasPort = true;
        }

        if (host.isEmpty()) {
            return false;
        }
        if (host.equalsIgnoreCase("localhost")) {
            return true;
        }
        if (isIpv4Literal(host)) {
            return true;
        }
        if (hasPort) {
            return isValidHostname(host, false);
        }
        return isValidHostname(host, true);
    }

    private static boolean isValidPort(String port) {
        if (port.isEmpty() || port.length() > 5) {
            return false;
        }
        int parsed = 0;
        for (int i = 0; i < port.length(); i++) {
            char c = port.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
            parsed = parsed * 10 + (c - '0');
        }
        return parsed >= 1 && parsed <= 65535;
    }

    private static boolean isIpv4Literal(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) {
            return false;
        }
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) {
                return false;
            }
            int octet = 0;
            for (int i = 0; i < part.length(); i++) {
                char c = part.charAt(i);
                if (c < '0' || c > '9') {
                    return false;
                }
                octet = octet * 10 + (c - '0');
            }
            if (octet > 255) {
                return false;
            }
        }
        return true;
    }

    private static boolean isIpv6Literal(String host) {
        if (host.isEmpty() || !host.contains(":")) {
            return false;
        }
        for (int i = 0; i < host.length(); i++) {
            char c = host.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex && c != ':' && c != '.') {
                return false;
            }
        }
        return true;
    }

    private static boolean isValidHostname(String host, boolean requirePublicTld) {
        if (host.length() > 253) {
            return false;
        }
        String[] labels = host.split("\\.", -1);
        if (requirePublicTld && labels.length < 2) {
            return false;
        }
        for (String label : labels) {
            if (label.isEmpty() || label.length() > 63 || label.startsWith("-") || label.endsWith("-")) {
                return false;
            }
            for (int i = 0; i < label.length(); i++) {
                char c = label.charAt(i);
                boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-';
                if (!ok) {
                    return false;
                }
            }
        }
        if (!requirePublicTld) {
            return true;
        }
        String tld = labels[labels.length - 1];
        if (tld.toLowerCase(Locale.ROOT).startsWith("xn--") && tld.length() > 4) {
            return true;
        }
        if (tld.length() < 2) {
            return false;
        }
        for (int i = 0; i < tld.length(); i++) {
            char c = tld.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z'))) {
                return false;
            }
        }
        return true;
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
