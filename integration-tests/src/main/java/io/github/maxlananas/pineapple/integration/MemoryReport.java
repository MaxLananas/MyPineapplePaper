package io.github.maxlananas.pineapple.integration;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Compares the memory of loaded chunks in the normal and the tall world.
 */
final class MemoryReport {

    private static final int RADIUS = 12;
    // Far away from the mountain and from everything the other tests touch
    private static final int OFFSET = 400;

    private final JavaPlugin plugin;
    private final Checks checks;

    MemoryReport(final JavaPlugin plugin) {
        this.plugin = plugin;
        this.checks = new Checks(plugin.getLogger(), "memory");
    }

    private static long usedMemory() {
        for (int run = 0; run < 3; run++) {
            System.gc();
        }
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
    }

    void run() {
        final World normal = Bukkit.getWorlds().getFirst();
        final World tall = Bukkit.getWorld(HeightTestPlugin.TALL_WORLD);
        this.measure(normal, OFFSET, () -> this.measure(tall, OFFSET, this.checks::done));
    }

    private void measure(final World world, final int offset, final Runnable next) {
        final long before = usedMemory();
        final long start = System.nanoTime();
        final List<CompletableFuture<Chunk>> chunks = new ArrayList<>();
        for (int x = -RADIUS; x <= RADIUS; x++) {
            for (int z = -RADIUS; z <= RADIUS; z++) {
                chunks.add(world.getChunkAtAsync(offset + x, offset + z).thenApply(chunk -> {
                    chunk.addPluginChunkTicket(this.plugin);
                    return chunk;
                }));
            }
        }
        CompletableFuture.allOf(chunks.toArray(new CompletableFuture[0])).thenRun(() -> {
            final long millis = (System.nanoTime() - start) / 1_000_000L;
            Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
                final long perChunk = (usedMemory() - before) / chunks.size();
                this.checks.info("MEMORY world=" + world.getName() + " height=" + (world.getMaxHeight() - world.getMinHeight()) + " chunks=" + chunks.size() + " bytesPerChunk=" + perChunk + " generationMillis=" + millis);
                // This includes the unfinished chunks around them, which there are more than twice as many of
                this.checks.that("memory of a chunk in " + world.getName(), perChunk < 500_000L, perChunk + " bytes");
                // The script looks into the memory meanwhile
                Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
                    for (final CompletableFuture<Chunk> chunk : chunks) {
                        chunk.join().removePluginChunkTicket(this.plugin);
                    }
                    Bukkit.getScheduler().runTaskLater(this.plugin, next, 400);
                }, 100);
            }, 40);
        });
    }
}
