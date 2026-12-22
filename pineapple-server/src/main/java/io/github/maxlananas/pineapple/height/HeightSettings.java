package io.github.maxlananas.pineapple.height;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jspecify.annotations.Nullable;

/**
 * The vertical limits set by the owner of the server.
 *
 * @param worlds           the range of each tall world, by lower case name or key
 * @param clientViewHeight the height of the part of a tall world each client sees
 * @param allowShrinking   whether a world may lose height, which deletes the blocks outside
 */
public record HeightSettings(Map<String, HeightRange> worlds, int clientViewHeight, boolean allowShrinking) {

    /**
     * Name of the file in the configuration directory.
     */
    public static final String FILE_NAME = "mypineapplepaper.yml";

    static final HeightSettings DEFAULT = new HeightSettings(Map.of(), TallWorld.MAX_VIEW_HEIGHT, false);

    private static final String TALL_WORLDS = "tall-worlds";
    private static final String CLIENT_VIEW_HEIGHT = "client-view-height";
    private static final String ALLOW_SHRINKING = "allow-shrinking";
    private static final String DEFAULT_FILE = """
        # Vertical limits of MyPineapplePaper. Changes need a restart.

        # Worlds that are taller than usual, by name or key. All other worlds keep their normal height.
        #   min-y: lowest block, a multiple of 16, -16384 or higher
        #   max-y: highest block, one below a multiple of 16, 16383 or lower
        # Example, tall enough for Mount Everest (8848):
        #   everest:
        #     min-y: -64
        #     max-y: 10239
        tall-worlds: {}

        # Vanilla clients cannot display more than 4064 blocks of height. In a tall world each player sees a part of this
        # height that moves along with them. Lower values (at least 1536, multiple of 32) are lighter for clients.
        client-view-height: 4064

        # A world that loses height loses all blocks outside its new limits. The server refuses to load such a world unless
        # this is true.
        allow-shrinking: false
        """;

    /**
     * Reads the settings, and creates the file if there is none.
     *
     * @param directory the configuration directory
     * @return the settings
     * @throws IOException if the file cannot be read or written
     */
    public static HeightSettings load(final Path directory) throws IOException {
        final Path file = directory.resolve(FILE_NAME);
        if (Files.notExists(file)) {
            Files.createDirectories(directory);
            Files.writeString(file, DEFAULT_FILE, StandardCharsets.UTF_8);
        }
        return parse(Files.readString(file, StandardCharsets.UTF_8), file.toString());
    }

    /**
     * Reads the settings from text.
     *
     * @param text the YAML text
     * @param name how to call the text in error messages
     * @return the settings
     */
    public static HeightSettings parse(final String text, final String name) {
        final YamlConfiguration yaml = new YamlConfiguration();
        // World names may contain dots
        yaml.options().pathSeparator('\n');
        try {
            yaml.loadFromString(text);
        } catch (final InvalidConfigurationException ex) {
            throw new IllegalArgumentException(name + " is not valid YAML", ex);
        }

        final Map<String, HeightRange> worlds = new LinkedHashMap<>();
        final ConfigurationSection section = yaml.getConfigurationSection(TALL_WORLDS);
        if (section != null) {
            for (final String world : section.getKeys(false)) {
                worlds.put(world.toLowerCase(Locale.ROOT), range(section.getConfigurationSection(world), name + ", world " + world));
            }
        } else if (yaml.get(TALL_WORLDS) != null) {
            throw new IllegalArgumentException(name + ": " + TALL_WORLDS + " must list worlds, or be {}");
        }

        final int viewHeight = yaml.getInt(CLIENT_VIEW_HEIGHT, DEFAULT.clientViewHeight);
        try {
            // Checks the height before a player depends on it
            new TallWorld(new HeightRange(HeightRange.LOWEST_Y, HeightRange.HIGHEST_Y), viewHeight);
        } catch (final IllegalArgumentException ex) {
            throw new IllegalArgumentException(name + ": " + ex.getMessage(), ex);
        }
        return new HeightSettings(Map.copyOf(worlds), viewHeight, yaml.getBoolean(ALLOW_SHRINKING, DEFAULT.allowShrinking));
    }

    private static HeightRange range(final @Nullable ConfigurationSection world, final String name) {
        if (world == null || !world.isInt("min-y") || !world.isInt("max-y")) {
            throw new IllegalArgumentException(name + ": min-y and max-y must both be set to whole numbers");
        }
        try {
            return new HeightRange(world.getInt("min-y"), world.getInt("max-y"));
        } catch (final IllegalArgumentException ex) {
            throw new IllegalArgumentException(name + ": " + ex.getMessage(), ex);
        }
    }

    /**
     * Finds the configured range of a world.
     *
     * @param name the name of the world
     * @param key  the key of the world
     * @return the range, or {@code null} if the world keeps its normal height
     */
    public @Nullable HeightRange rangeOf(final String name, final String key) {
        final HeightRange byName = this.worlds.get(name.toLowerCase(Locale.ROOT));
        return byName != null ? byName : this.worlds.get(key.toLowerCase(Locale.ROOT));
    }
}
