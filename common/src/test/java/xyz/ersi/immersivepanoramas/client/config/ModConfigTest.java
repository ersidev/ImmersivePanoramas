package xyz.ersi.immersivepanoramas.client.config;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import xyz.ersi.immersivepanoramas.client.config.ModConfig.CaptureResolution;
import xyz.ersi.immersivepanoramas.client.config.ModConfig.FilterMode;
import xyz.ersi.immersivepanoramas.platform.TestPlatformHelper;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModConfigTest {

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        TestPlatformHelper.setConfigDir(tempDir.resolve("config"));
        TestPlatformHelper.setGameDir(tempDir.resolve("game"));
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
    void legacySingleListConfigPortsWorldsAndServersIntoSeparateLists() throws IOException {
        Path gameDir = tempDir.resolve("game");
        Files.createDirectories(gameDir.resolve("saves").resolve("Survival"));
        Files.createDirectories(gameDir.resolve("saves").resolve("play.myworld.com"));
        Files.createDirectories(gameDir.resolve("saves").resolve("SharedName"));

        CompoundTag serversRoot = new CompoundTag();
        ListTag serversList = new ListTag();
        CompoundTag serverOne = new CompoundTag();
        serverOne.putString("name", "My SMP");
        serverOne.putString("ip", "smp.example.org:25565");
        serversList.add(serverOne);
        CompoundTag serverTwo = new CompoundTag();
        serverTwo.putString("name", "SharedName");
        serverTwo.putString("ip", "10.0.0.5");
        serversList.add(serverTwo);
        serversRoot.put("servers", serversList);
        try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(gameDir.resolve("servers.dat")))) {
            NbtIo.write(serversRoot, out);
        }

        Path legacyPath = ModConfig.getLegacyConfigPath();
        Files.createDirectories(legacyPath.getParent());
        Files.writeString(legacyPath, """
            {
              "enabled": true,
              "filterMode": "BLOCK_LIST",
              "filteredWorlds": [
                "survival",
                "play.myworld.com",
                "SharedName",
                "My SMP",
                "smp.example.org:25565",
                "play.hypixel.net",
                "127.0.0.1:25565",
                "[::1]:25565",
                "localhost",
                "Deleted World",
                "1.21.4"
              ]
            }
            """);

        ModConfig config = new ModConfig();
        config.load();

        // known singleplayer worlds stay in filteredWorlds with canonical folder casing
        assertTrue(config.containsWorld("Survival"));
        assertTrue(config.containsWorld("play.myworld.com"));
        assertFalse(config.containsServer("play.myworld.com"));

        // ambiguous entry present in both saves and servers dat is kept in both lists
        assertTrue(config.containsWorld("SharedName"));
        assertTrue(config.containsServer("SharedName"));

        // known servers and server-like addresses move to filteredServers
        assertTrue(config.containsServer("My SMP"));
        assertTrue(config.containsServer("smp.example.org:25565"));
        assertTrue(config.containsServer("play.hypixel.net"));
        assertTrue(config.containsServer("127.0.0.1:25565"));
        assertTrue(config.containsServer("[::1]:25565"));
        assertTrue(config.containsServer("localhost"));
        assertFalse(config.containsWorld("My SMP"));
        assertFalse(config.containsWorld("smp.example.org:25565"));
        assertFalse(config.containsWorld("play.hypixel.net"));
        assertFalse(config.containsWorld("127.0.0.1:25565"));
        assertFalse(config.containsWorld("[::1]:25565"));
        assertFalse(config.containsWorld("localhost"));

        // unknown non-address entries remain in filteredWorlds
        assertTrue(config.containsWorld("Deleted World"));
        assertTrue(config.containsWorld("1.21.4"));
        assertFalse(config.containsServer("Deleted World"));
        assertFalse(config.containsServer("1.21.4"));

        // migrated config is persisted with filteredServers so migration only runs once
        String savedJson = Files.readString(ModConfig.getConfigPath());
        assertTrue(savedJson.contains("\"filteredServers\""));
    }

    @Test
    void newConfigWithEmptyFilteredServersIsNotRemigrated() throws IOException {
        Path configPath = ModConfig.getConfigPath();
        Files.createDirectories(configPath.getParent());
        Files.writeString(configPath, """
            {
              "filteredWorlds": ["play.example.com"],
              "filteredServers": []
            }
            """);

        ModConfig config = new ModConfig();
        config.load();

        assertTrue(config.containsWorld("play.example.com"));
        assertFalse(config.containsServer("play.example.com"));
    }

    @Test
    void serverAddressHeuristicDistinguishesAddressesFromWorldNames() {
        assertTrue(ModConfig.looksLikeServerAddress("localhost"));
        assertTrue(ModConfig.looksLikeServerAddress("localhost:25565"));
        assertTrue(ModConfig.looksLikeServerAddress("127.0.0.1"));
        assertTrue(ModConfig.looksLikeServerAddress("192.168.1.42:25565"));
        assertTrue(ModConfig.looksLikeServerAddress("[::1]"));
        assertTrue(ModConfig.looksLikeServerAddress("[2001:db8::1]:25565"));
        assertTrue(ModConfig.looksLikeServerAddress("2001:db8::1"));
        assertTrue(ModConfig.looksLikeServerAddress("play.hypixel.net"));
        assertTrue(ModConfig.looksLikeServerAddress("mc.example.com:25565"));
        assertTrue(ModConfig.looksLikeServerAddress("lan-host:25565"));

        assertFalse(ModConfig.looksLikeServerAddress("New World"));
        assertFalse(ModConfig.looksLikeServerAddress("Survival"));
        assertFalse(ModConfig.looksLikeServerAddress("1.21.4"));
        assertFalse(ModConfig.looksLikeServerAddress("26.3"));
        assertFalse(ModConfig.looksLikeServerAddress("999.999.999.999"));
        assertFalse(ModConfig.looksLikeServerAddress("example.com:99999"));
    }
}
