package dev.th7bo.modupdater.instance;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import dev.th7bo.modupdater.setup.ModrinthHooks;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Which Minecraft version an instance is on, read from the launcher's own files
 * every time the updater runs.
 *
 * <p>{@code mc.version} in {@code modupdater.properties} is written once, by the
 * installer, and nothing updates it afterwards. Switching an instance from 26.1.2
 * to 26.2 in the launcher therefore left the updater filtering the manifest
 * against the version the instance had stopped using: it kept offering builds for
 * the old line and never saw the new one.
 *
 * <p>The launcher files that hold the answer sit one directory further out than
 * {@code modupdater.properties} does — the properties file lives beside
 * {@code mods/} inside the game directory, while Prism's {@code mmc-pack.json}
 * and {@code instance.cfg} belong to the instance folder that contains it.
 *
 * <p>Sources are tried most authoritative first, and every one of them is
 * optional: an unreadable, missing or future-shaped file means "unknown", which
 * leaves the configured version in charge rather than blocking a launch.
 */
public final class GameVersion {

    /** {@code [main/INFO] (FabricLoader) Loading Minecraft 26.2 with Fabric Loader 0.17.2} */
    private static final Pattern LOADER_LINE =
            Pattern.compile("Loading Minecraft (\\S+) with ");

    /** Forge and NeoForge pass the version to their own launcher instead. */
    private static final Pattern FML_LINE =
            Pattern.compile("--fml\\.mcVersion,\\s*([^,\\]\\s]+)");

    /** A release, a snapshot ({@code 25w14a}) or a pre-release — never a sentence. */
    private static final Pattern VERSION = Pattern.compile("[0-9][A-Za-z0-9._+-]{0,31}");

    /** Enough of the log to cover the startup banner without reading a whole session. */
    private static final int LOG_LINES = 400;

    private static final Gson GSON = new Gson();

    private GameVersion() {
    }

    /**
     * @param modsDir the instance's {@code mods/} folder
     * @return the version the launcher has this instance set to, or null when
     *         nothing on disk says
     */
    public static String detect(Path modsDir) {
        if (modsDir == null) {
            return null;
        }

        Path gameDir = modsDir.toAbsolutePath().normalize().getParent();
        if (gameDir == null) {
            return null;
        }
        Path instanceDir = gameDir.getParent();

        return firstOf(
                // Prism / MultiMC. The pack belongs to the instance folder, but
                // MultiMC instances predating the .minecraft split keep mods in
                // the instance folder itself, so both levels are tried.
                () -> fromPrismPack(resolve(instanceDir, "mmc-pack.json")),
                () -> fromPrismPack(gameDir.resolve("mmc-pack.json")),
                () -> fromInstanceCfg(resolve(instanceDir, "instance.cfg")),

                // Modrinth App: the database it launches from.
                () -> ModrinthHooks.gameVersion(gameDir),
                () -> fromModrinthProfile(gameDir.resolve("profile.json")),

                // Last resort, and the only source that can itself be stale: it
                // says what the game was last started as, not what the launcher
                // would start now.
                () -> fromLatestLog(gameDir.resolve("logs").resolve("latest.log")));
    }

    /** The {@code net.minecraft} component version out of Prism's mmc-pack.json. */
    public static String fromPrismPack(Path packFile) {
        JsonObject root = readJson(packFile);
        if (root == null) {
            return null;
        }

        JsonElement components = root.get("components");
        if (components == null || !components.isJsonArray()) {
            return null;
        }

        for (JsonElement element : components.getAsJsonArray()) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject component = element.getAsJsonObject();
            if (!"net.minecraft".equals(string(component, "uid"))) {
                continue;
            }
            return string(component, "version");
        }

        return null;
    }

    /** MultiMC's older layout, which names the version in instance.cfg instead. */
    static String fromInstanceCfg(Path cfg) {
        if (cfg == null || !Files.isRegularFile(cfg)) {
            return null;
        }

        Properties properties = new Properties();
        try (var reader = Files.newBufferedReader(cfg, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException | IllegalArgumentException e) {
            return null;
        }

        return properties.getProperty("IntendedVersion");
    }

    /** Modrinth App wrote a profile.json before it moved this into app.db. */
    static String fromModrinthProfile(Path profileFile) {
        JsonObject root = readJson(profileFile);
        if (root == null) {
            return null;
        }

        String direct = string(root, "game_version");
        if (direct != null) {
            return direct;
        }

        JsonElement metadata = root.get("metadata");
        return metadata != null && metadata.isJsonObject()
                ? string(metadata.getAsJsonObject(), "game_version")
                : null;
    }

    /** What the loader announced the last time the game actually started. */
    static String fromLatestLog(Path log) {
        if (log == null || !Files.isRegularFile(log)) {
            return null;
        }

        try (Stream<String> lines = Files.lines(log, StandardCharsets.UTF_8)) {
            return lines.limit(LOG_LINES)
                    .map(GameVersion::versionInLogLine)
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElse(null);
        } catch (IOException | UncheckedIOException e) {
            // Not UTF-8, still being written, or gone between the check and the
            // read — none of which is worth a word to the user.
            return null;
        }
    }

    private static String versionInLogLine(String line) {
        for (Pattern pattern : List.of(LOADER_LINE, FML_LINE)) {
            Matcher matcher = pattern.matcher(line);
            if (matcher.find()) {
                return matcher.group(1);
            }
        }
        return null;
    }

    private static JsonObject readJson(Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            return null;
        }

        try {
            return GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), JsonObject.class);
        } catch (IOException | JsonParseException | IllegalStateException e) {
            return null;
        }
    }

    private static String string(JsonObject object, String member) {
        JsonElement value = object.get(member);
        if (value == null || !value.isJsonPrimitive()) {
            return null;
        }
        String text = value.getAsString();
        return text.isBlank() ? null : text.trim();
    }

    private static Path resolve(Path directory, String name) {
        return directory == null ? null : directory.resolve(name);
    }

    @SafeVarargs
    private static String firstOf(Supplier<String>... sources) {
        for (Supplier<String> source : sources) {
            String version = source.get();
            if (version == null) {
                continue;
            }
            String trimmed = version.trim();
            if (VERSION.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        return null;
    }
}
