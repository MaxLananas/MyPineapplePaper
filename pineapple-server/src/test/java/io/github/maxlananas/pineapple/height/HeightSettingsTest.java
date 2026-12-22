package io.github.maxlananas.pineapple.height;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.bukkit.support.environment.VanillaFeature;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@VanillaFeature
class HeightSettingsTest {

    @Test
    void newServersChangeNothing(@TempDir final Path directory) throws IOException {
        final HeightSettings created = HeightSettings.load(directory.resolve("config"));
        assertEquals(Map.of(), created.worlds());
        assertEquals(4064, created.clientViewHeight());
        assertTrue(!created.allowShrinking());

        assertTrue(Files.readString(directory.resolve("config").resolve(HeightSettings.FILE_NAME)).contains("max-y: 10239"));
        assertEquals(created, HeightSettings.load(directory.resolve("config")), "the created file can be read again");
    }

    @Test
    void readsWorldsByNameAndKey() {
        final HeightSettings settings = HeightSettings.parse("""
            tall-worlds:
              Everest:
                min-y: -64
                max-y: 10239
              minecraft:overworld:
                min-y: -128
                max-y: 1023
              v1.0:
                min-y: 0
                max-y: 4095
            client-view-height: 2048
            allow-shrinking: true
            """, "test");
        assertEquals(new HeightRange(-64, 10239), settings.rangeOf("everest", "minecraft:everest"));
        assertEquals(new HeightRange(-128, 1023), settings.rangeOf("world", "minecraft:overworld"));
        assertEquals(new HeightRange(0, 4095), settings.rangeOf("V1.0", "minecraft:v1.0"));
        assertNull(settings.rangeOf("world_nether", "minecraft:the_nether"));
        assertEquals(2048, settings.clientViewHeight());
        assertTrue(settings.allowShrinking());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "tall-worlds: [everest]",
        "tall-worlds: {everest: 10239}",
        "tall-worlds: {everest: {max-y: 10239}}",
        "tall-worlds: {everest: {min-y: -64, max-y: 10240}}",
        "tall-worlds: {everest: {min-y: -64, max-y: high}}",
        "tall-worlds: {everest: {min-y: -64, max-y: 99999999999}}",
        "tall-worlds: {everest: {min-y: -64, max-y: 32767}}",
        "client-view-height: 5000",
        "tall-worlds: {"
    })
    void neverIgnoresMistakes(final String text) {
        // A world that silently went back to its normal height would lose its blocks
        final IllegalArgumentException problem = assertThrows(IllegalArgumentException.class, () -> HeightSettings.parse(text, "the file"));
        assertTrue(problem.getMessage().startsWith("the file"), problem.getMessage());
    }
}
