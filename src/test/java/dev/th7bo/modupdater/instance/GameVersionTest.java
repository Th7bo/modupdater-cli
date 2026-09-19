package dev.th7bo.modupdater.instance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class GameVersionTest {

    private static String pack(String version) {
        return """
                {
                  "components": [
                    { "uid": "org.lwjgl3", "version": "3.3.3" },
                    { "cachedName": "Minecraft", "uid": "net.minecraft", "version": "%s" },
                    { "uid": "net.fabricmc.fabric-loader", "version": "0.17.2" }
                  ],
                  "formatVersion": 1
                }
                """.formatted(version);
    }

    /** @return the mods directory of a Prism-shaped instance */
    private static Path prism(Path root, String packJson) throws IOException {
        Path mods = Files.createDirectories(root.resolve(".minecraft").resolve("mods"));
        if (packJson != null) {
            Files.writeString(root.resolve("mmc-pack.json"), packJson);
        }
        return mods;
    }

    @Test
    void readsPrismsPackFromTheInstanceFolder(@TempDir Path root) throws IOException {
        // The pack sits one directory further out than modupdater.properties:
        // properties beside mods/ in .minecraft, pack in the instance folder.
        assertEquals("26.2", GameVersion.detect(prism(root, pack("26.2"))));
    }

    @Test
    void seesTheNewVersionAfterTheInstanceIsMovedToIt(@TempDir Path root) throws IOException {
        Path mods = prism(root, pack("26.1.2"));
        assertEquals("26.1.2", GameVersion.detect(mods));

        Files.writeString(root.resolve("mmc-pack.json"), pack("26.2"));

        assertEquals("26.2", GameVersion.detect(mods), "re-read, never remembered");
    }

    @Test
    void readsAPackBesideModsForOlderMultiMcLayouts(@TempDir Path root) throws IOException {
        Path mods = Files.createDirectories(root.resolve("mods"));
        Files.writeString(root.resolve("mmc-pack.json"), pack("1.12.2"));

        assertEquals("1.12.2", GameVersion.detect(mods));
    }

    @Test
    void fallsBackToTheIntendedVersionInInstanceCfg(@TempDir Path root) throws IOException {
        Path mods = prism(root, null);
        Files.writeString(root.resolve("instance.cfg"), "name=Old\nIntendedVersion=1.7.10\n");

        assertEquals("1.7.10", GameVersion.detect(mods));
    }

    @Test
    void readsModrinthsProfileJson(@TempDir Path root) throws IOException {
        Path mods = Files.createDirectories(root.resolve("mods"));
        Files.writeString(root.resolve("profile.json"),
                "{\"metadata\":{\"game_version\":\"1.21.4\",\"loader\":\"fabric\"}}");

        assertEquals("1.21.4", GameVersion.detect(mods));
    }

    @Test
    void readsTheStartupBannerWhenNothingElseSays(@TempDir Path root) throws IOException {
        Path mods = Files.createDirectories(root.resolve("mods"));
        Files.createDirectories(root.resolve("logs"));
        Files.writeString(root.resolve("logs").resolve("latest.log"), """
                [12:00:00] [main/INFO]: Loading 42 mods:
                [12:00:01] [main/INFO] (FabricLoader) Loading Minecraft 26.2 with Fabric Loader 0.17.2
                """);

        assertEquals("26.2", GameVersion.detect(mods));
    }

    @Test
    void prefersThePackOverTheLog(@TempDir Path root) throws IOException {
        // The log says what was last launched; the pack says what will be.
        Path mods = prism(root, pack("26.2"));
        Files.createDirectories(root.resolve(".minecraft").resolve("logs"));
        Files.writeString(root.resolve(".minecraft").resolve("logs").resolve("latest.log"),
                "[main/INFO] (FabricLoader) Loading Minecraft 26.1.2 with Fabric Loader 0.17.2\n");

        assertEquals("26.2", GameVersion.detect(mods));
    }

    @Test
    void ignoresLogLinesThatAreNotAVersion(@TempDir Path root) throws IOException {
        Path mods = Files.createDirectories(root.resolve("mods"));
        Files.createDirectories(root.resolve("logs"));
        Files.writeString(root.resolve("logs").resolve("latest.log"),
                "[main/INFO]: Loading Minecraft assets with the resource loader\n");

        assertNull(GameVersion.detect(mods));
    }

    @Test
    void toleratesAMalformedPack(@TempDir Path root) throws IOException {
        assertNull(GameVersion.detect(prism(root, "{ not json")));
    }

    @Test
    void saysNothingWhenTheLauncherLeftNothingToRead(@TempDir Path root) throws IOException {
        assertNull(GameVersion.detect(prism(root, null)));
    }

    @Test
    void handlesAModsDirectoryWithNoParent() {
        assertNull(GameVersion.detect(null));
    }
}
