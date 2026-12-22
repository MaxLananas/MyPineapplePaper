package io.github.maxlananas.pineapple.height;

import com.mojang.logging.LogUtils;
import com.mojang.serialization.Lifecycle;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.WritableRegistry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Gives worlds the height from the {@link HeightSettings}.
 */
public final class TallWorlds {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String NAMESPACE = "mypineapplepaper";
    private static final String RECORD_FILE = "mypineapplepaper-height.properties";
    private static final String MIN_Y = "min-y";
    private static final String MAX_Y = "max-y";

    private static volatile HeightSettings settings = HeightSettings.DEFAULT;

    private TallWorlds() {
    }

    /**
     * Reads the settings. This has to happen before the registries are loaded.
     *
     * @param directory the configuration directory
     * @throws UncheckedIOException if the file cannot be read or written
     */
    public static void load(final Path directory) {
        try {
            settings = HeightSettings.load(directory);
        } catch (final IOException ex) {
            throw new UncheckedIOException("Could not read " + directory.resolve(HeightSettings.FILE_NAME), ex);
        }
    }

    /**
     * Adds a tall variant of each dimension type for each configured range. Clients only accept dimension types they have
     * been told about when they joined, so all of them have to be registered from the start.
     *
     * @param registry the registry that is being filled
     * @param key      the key of the new entry
     * @param value    the new entry
     * @param <T>      the type of the entry
     */
    @SuppressWarnings("unchecked")
    public static <T> void registerVariants(final WritableRegistry<T> registry, final ResourceKey<T> key, final T value) {
        if (!(value instanceof final DimensionType type)) {
            return;
        }
        settings.worlds().values().stream().distinct().sorted((a, b) -> variantId(key.identifier(), a).compareTo(variantId(key.identifier(), b))).forEach(range -> {
            final ResourceKey<T> variant = ResourceKey.create(registry.key(), variantId(key.identifier(), range));
            // A portal or a chorus fruit must not bring players from a high place back down to the vanilla height
            registry.register(variant, (T) withHeight(type, range.minY(), range.height(), range.height()), new RegistrationInfo(Optional.empty(), Lifecycle.stable()));
        });
    }

    private static Identifier variantId(final Identifier type, final HeightRange range) {
        return Identifier.fromNamespaceAndPath(NAMESPACE, type.getNamespace() + "/" + type.getPath() + "/" + range.minY() + "_" + range.maxY());
    }

    private static DimensionType withHeight(final DimensionType type, final int minY, final int height, final int logicalHeight) {
        return new DimensionType(
            type.hasFixedTime(),
            type.hasSkyLight(),
            type.hasCeiling(),
            type.hasEnderDragonFight(),
            type.coordinateScale(),
            minY,
            height,
            logicalHeight,
            type.infiniburn(),
            type.ambientLight(),
            type.monsterSettings(),
            type.skybox(),
            type.cardinalLightType(),
            type.attributes(),
            type.timelines(),
            type.defaultClock()
        );
    }

    /**
     * Gives a world its configured height, just before it is created or loaded.
     *
     * @param registries the registries
     * @param directory  the directory of the world
     * @param name       the name of the world
     * @param key        the key of the world
     * @param stem       the world as it would be without this server's settings
     * @return the world with the configured height
     */
    public static LevelStem apply(final RegistryAccess registries, final Path directory, final String name, final Identifier key, final LevelStem stem) {
        final DimensionType type = stem.type().value();
        final HeightRange usual = HeightRange.ofDimension(type.minY(), type.height());
        final HeightRange configured = settings.rangeOf(name, key.toString());
        protectBlocks(directory, name, configured == null ? usual : configured, configured != null);
        if (configured == null || configured.equals(usual)) {
            return stem;
        }

        final ResourceKey<DimensionType> typeKey = stem.type().unwrapKey().orElseThrow(() -> new IllegalStateException("The dimension type of world " + name + " has no key"));
        final Holder<DimensionType> variant = registries.lookupOrThrow(Registries.DIMENSION_TYPE)
            .getOrThrow(ResourceKey.create(Registries.DIMENSION_TYPE, variantId(typeKey.identifier(), configured)));
        LOGGER.info("World {} goes from Y {} to {}, instead of {} to {}", name, configured.minY(), configured.maxY(), usual.minY(), usual.maxY());
        return new LevelStem(variant, stem.generator());
    }

    // Chunks are saved without the sections outside the world, so loading a tall world with less height would delete them
    private static void protectBlocks(final Path directory, final String name, final HeightRange range, final boolean configured) {
        final Path file = directory.resolve(RECORD_FILE);
        try {
            if (Files.exists(file)) {
                final HeightRange saved = readRecord(file);
                if (range.equals(saved)) {
                    return;
                }
                if (!range.contains(saved)) {
                    if (!settings.allowShrinking()) {
                        throw new IllegalStateException(
                            "World " + name + " was saved with Y " + saved.minY() + " to " + saved.maxY() + ", but would now be loaded with Y " + range.minY() + " to " + range.maxY()
                                + ". All blocks outside would be deleted. Restore its limits in " + HeightSettings.FILE_NAME + ", or set allow-shrinking to true if this is what you want."
                        );
                    }
                    LOGGER.warn("World {} loses its blocks outside Y {} to {}, because allow-shrinking is set", name, range.minY(), range.maxY());
                }
            } else if (!configured) {
                // Never touched by this server's settings
                return;
            }
            writeRecord(file, range);
        } catch (final IOException ex) {
            throw new UncheckedIOException("Could not check the height world " + name + " was saved with", ex);
        }
    }

    private static HeightRange readRecord(final Path file) throws IOException {
        final Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        try {
            return new HeightRange(Integer.parseInt(properties.getProperty(MIN_Y)), Integer.parseInt(properties.getProperty(MAX_Y)));
        } catch (final IllegalArgumentException ex) {
            throw new IOException(file + " is damaged", ex);
        }
    }

    private static void writeRecord(final Path file, final HeightRange range) throws IOException {
        final Properties properties = new Properties();
        properties.setProperty(MIN_Y, Integer.toString(range.minY()));
        properties.setProperty(MAX_Y, Integer.toString(range.maxY()));
        Files.createDirectories(file.getParent());
        try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            properties.store(writer, "The height this world was last loaded with. MyPineapplePaper uses this to protect blocks from being deleted.");
        }
    }

    /**
     * Creates the windows of a world.
     *
     * @param level the world
     * @return the windows, or {@code null} if clients can see the whole world
     */
    public static @Nullable TallWorld windowsFor(final LevelHeightAccessor level) {
        if (HeightRange.fitsClient(level.getMinY(), level.getHeight())) {
            return null;
        }
        HeightWire.enable();
        return new TallWorld(HeightRange.ofDimension(level.getMinY(), level.getHeight()), settings.clientViewHeight());
    }

    /**
     * Creates the version of a dimension type that is sent to clients.
     *
     * @param type the dimension type
     * @return the same type with a height clients accept
     */
    public static DimensionType forClients(final DimensionType type) {
        if (HeightRange.fitsClient(type.minY(), type.height())) {
            return type;
        }
        final HeightRange view = new TallWorld(HeightRange.ofDimension(type.minY(), type.height()), settings.clientViewHeight()).view();
        return withHeight(type, view.minY(), view.height(), Math.min(type.logicalHeight(), view.height()));
    }
}
