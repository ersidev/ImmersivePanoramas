package xyz.ersi.immersivepanoramas.client.config;

import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.MinecraftServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import xyz.ersi.immersivepanoramas.client.config.ModConfig.CaptureResolution;
import xyz.ersi.immersivepanoramas.client.config.ModConfig.FilterMode;
import xyz.ersi.immersivepanoramas.platform.TestPlatformHelper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModConfigTest {

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        TestPlatformHelper.setConfigDir(tempDir);
        TestPlatformHelper.reset();
    }

    @AfterEach
    void tearDown() {
        TestPlatformHelper.reset();
    }

    @Test
    void worldAndServerFiltersStaySeparateAndDeduplicateCleanly() {
        ModConfig config = new ModConfig();
        assertFalse(config.containsServer(null));
        assertFalse(config.containsServer("   "));
        assertFalse(config.containsWorld(null));
        assertFalse(config.containsWorld(""));

        config.setServerFiltered("  Play.Example.COM  ", true);
        assertTrue(config.containsServer("play.example.com"));
        assertTrue(config.containsServer(" PLAY.EXAMPLE.COM "));
        assertFalse(config.containsWorld("play.example.com"));

        // replacing with different casing should not duplicate entries
        config.setServerFiltered("play.example.com", true);
        assertEquals(1, config.filteredServers.size());

        // adding a world with the same name keeps both lists independent
        config.setWorldFiltered("play.example.com", true);
        assertTrue(config.containsWorld("play.example.com"));
        assertFalse(config.containsWorld("PLAY.EXAMPLE.COM"));

        config.setServerFiltered("PLAY.EXAMPLE.COM", false);
        assertFalse(config.containsServer("play.example.com"));
        assertTrue(config.containsWorld("play.example.com"));

        config.setWorldFiltered("play.example.com", false);
        assertFalse(config.containsWorld("play.example.com"));
    }

    @Test
    void saveAndLoadRoundTripPreservesSettings() {
        ModConfig saved = new ModConfig();
        saved.enabled = false;
        saved.alignPlayerRotation = false;
        saved.enableSingleplayer = false;
        saved.enableMultiplayer = true;
        saved.captureResolution = CaptureResolution.ULTRA;
        saved.filterMode = FilterMode.ALLOW_LIST;
        saved.setWorldFiltered("MyWorld", true);
        saved.setServerFiltered("play.example.com", true);
        saved.save();

        ModConfig loaded = new ModConfig();
        loaded.load();

        assertFalse(loaded.enabled);
        assertFalse(loaded.alignPlayerRotation);
        assertFalse(loaded.enableSingleplayer);
        assertTrue(loaded.enableMultiplayer);
        assertEquals(CaptureResolution.ULTRA, loaded.captureResolution);
        assertEquals(FilterMode.ALLOW_LIST, loaded.filterMode);
        assertEquals(tempDir.resolve("immersivepanoramas.json"), ModConfig.getConfigPath());
        assertTrue(loaded.containsWorld("MyWorld"));
        assertTrue(loaded.containsServer("PLAY.EXAMPLE.COM"));
        assertFalse(Files.exists(ModConfig.getConfigPath().resolveSibling(".immersivepanoramas.json.tmp")));
    }

    @Test
    void legacyConfigIsMigratedAndEmptyFolderRemoved() throws IOException {
        Path legacyPath = ModConfig.getLegacyConfigPath();
        Files.createDirectories(legacyPath.getParent());
        Files.writeString(legacyPath, "{\"enabled\":false,\"captureResolution\":\"HIGH\"}");

        ModConfig config = new ModConfig();
        config.load();

        assertFalse(config.enabled);
        assertEquals(CaptureResolution.HIGH, config.captureResolution);
        assertTrue(Files.isRegularFile(ModConfig.getConfigPath()));
        assertFalse(Files.exists(legacyPath));
        assertFalse(Files.exists(legacyPath.getParent()));

        // existing new config takes precedence over legacy config
        Files.createDirectories(legacyPath.getParent());
        Files.writeString(legacyPath, "{\"enabled\":true}");
        ModConfig reloaded = new ModConfig();
        reloaded.load();
        assertFalse(reloaded.enabled);
    }

    @Test
    void corruptOrEmptyConfigIsBackedUpAndNotOverwrittenOnLoad() throws IOException {
        Path configPath = ModConfig.getConfigPath();
        Files.createDirectories(configPath.getParent());
        String brokenJson = "{ \"enabled\": false, \"filterMode\": ";
        Files.writeString(configPath, brokenJson);

        ModConfig config = new ModConfig();
        config.load();

        assertTrue(config.enabled);
        assertEquals(FilterMode.BLOCK_LIST, config.filterMode);
        assertEquals(brokenJson, Files.readString(configPath));
        assertEquals(brokenJson, Files.readString(configPath.resolveSibling("immersivepanoramas.json.bak")));

        // empty file (GSON returns null) must also not overwrite
        Files.writeString(configPath, "   ");
        config.load();
        assertEquals("   ", Files.readString(configPath));
        assertEquals("   ", Files.readString(configPath.resolveSibling("immersivepanoramas.json.bak")));
    }

    @Test
    void legacyFilterModesDeserializeToBlockList() throws IOException {
        Path configPath = ModConfig.getConfigPath();
        Files.createDirectories(configPath.getParent());

        for (String legacyMode : new String[]{"DENY_LIST", "ALLOW_ALL"}) {
            Files.writeString(configPath, "{\"filterMode\":\"" + legacyMode + "\"}");
            ModConfig config = new ModConfig();
            config.load();
            assertEquals(FilterMode.BLOCK_LIST, config.filterMode);
        }
    }

    @Test
    void isWorldAndServerAllowedMatchIdsNamesAndToggles() {
        ModConfig config = new ModConfig();
        config.setWorldFiltered("My Display Name", true);
        config.setServerFiltered("play.example.com", true);

        // block list: matching fallback display name or primary ID blocks capture
        assertFalse(config.isWorldAllowed("world_folder", "My Display Name"));
        assertTrue(config.isWorldAllowed("other_folder", "Other World"));
        // trimmed & case-insensitive server IP match
        assertFalse(config.isServerAllowed("  PLAY.EXAMPLE.COM ", "Example Server"));
        assertTrue(config.isServerAllowed("other.server", "Other"));

        // server listed by display name also matches via fallback
        config.setServerFiltered("Survival SMP", true);
        assertFalse(config.isServerAllowed("127.0.0.1:25565", "Survival SMP"));

        // allow list flips behavior
        config.filterMode = FilterMode.ALLOW_LIST;
        assertTrue(config.isWorldAllowed("world_folder", "My Display Name"));
        assertFalse(config.isWorldAllowed("other_folder", "Other World"));
        assertTrue(config.isServerAllowed("play.example.com", "Example"));
        assertFalse(config.isServerAllowed("other.server", "Other"));

        // toggles disable capture regardless of list
        config.enableSingleplayer = false;
        assertFalse(config.isWorldAllowed("world_folder", "My Display Name"));
        assertTrue(config.isServerAllowed("play.example.com", "Example"));

        config.enableMultiplayer = false;
        assertFalse(config.isServerAllowed("play.example.com", "Example"));

        config.enableSingleplayer = true;
        config.enabled = false;
        assertFalse(config.isWorldAllowed("world_folder", "My Display Name"));
    }

    @Test
    void conflictingModRegistryDetectsLoadedConflict() {
        assertNull(ModConfig.findConflictingMod());
        TestPlatformHelper.setModLoaded("showmyworld", true);
        assertEquals("Show My World", ModConfig.findConflictingMod());
    }

    @Test
    void sessionCheckRejectsCustomIntegratedServersAndSyntheticWorlds() {
        assertTrue(ModConfig.isStandardSingleplayerServer(IntegratedServer.class));
        assertFalse(ModConfig.isStandardSingleplayerServer(null));
        assertFalse(ModConfig.isStandardSingleplayerServer(MinecraftServer.class));
        assertFalse(ModConfig.isStandardSingleplayerServer(Object.class));

        ModConfig config = new ModConfig();
        assertTrue(config.isSessionAllowed(IntegratedServer.class, "world", "My World", false, null, null));
        assertFalse(config.isSessionAllowed(MinecraftServer.class, "replay", "Replay", false, null, null));
        assertFalse(config.isSessionAllowed(MinecraftServer.class, "replay", "Replay", true, "play.example.com", "Example"));
        assertTrue(config.isSessionAllowed(null, null, null, true, "play.example.com", "Example"));
        assertFalse(config.isSessionAllowed(null, null, null, false, null, null));
    }
}
