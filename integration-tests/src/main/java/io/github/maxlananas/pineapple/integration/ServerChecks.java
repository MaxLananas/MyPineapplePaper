package io.github.maxlananas.pineapple.integration;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Pig;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

/**
 * Checks that need no player.
 */
final class ServerChecks implements Listener {

    // Around every limit there is: the world, the vanilla world, vanilla clients, 12 and 13 bits of Y, and both goals
    private static final int[] ALTITUDES = {
        -64, -63, -1, 0, 319, 320, 2031, 2032, 2047, 2048, 4095, 4096, 4097, 8191, 8192, 8847, 8848, 8849, 10001, 10238, 10239
    };
    private static final int X = 1000;
    private static final int Z = -1000;
    private static final int PLATFORM = 9000;
    private static final String ENTITY_NAME = "summit cross";

    private final JavaPlugin plugin;
    private final World world;
    private final List<String> events = new ArrayList<>();

    ServerChecks(final JavaPlugin plugin, final World world) {
        this.plugin = plugin;
        this.world = world;
    }

    @EventHandler
    public void onExplode(final BlockExplodeEvent event) {
        if (event.getBlock().getWorld() == this.world) {
            this.events.add("explode " + event.getBlock().getY() + " " + event.blockList().stream().allMatch(block -> Math.abs(block.getY() - event.getBlock().getY()) < 16));
        }
    }

    @EventHandler
    public void onSpawn(final EntitySpawnEvent event) {
        if (event.getEntity().getWorld() == this.world) {
            this.events.add("spawn " + event.getEntityType() + " " + event.getLocation().getBlockY());
        }
    }

    @EventHandler
    public void onChange(final EntityChangeBlockEvent event) {
        if (event.getBlock().getWorld() == this.world) {
            this.events.add("change " + event.getTo() + " " + event.getBlock().getY());
        }
    }

    private Block at(final int x, final int y, final int z) {
        return this.world.getBlockAt(X + x, y, Z + z);
    }

    private void later(final long ticks, final Runnable task) {
        Bukkit.getScheduler().runTaskLater(this.plugin, task, ticks);
    }

    void first() {
        final Checks checks = new Checks(this.plugin.getLogger(), "first");
        Bukkit.getPluginManager().registerEvents(this, this.plugin);

        final World normal = Bukkit.getWorlds().getFirst();
        checks.equal("normal world keeps its lowest block", -64, normal.getMinHeight());
        checks.equal("normal world keeps its height", 320, normal.getMaxHeight());
        checks.equal("tall world has its lowest block", -64, this.world.getMinHeight());
        checks.equal("tall world has its height", 10240, this.world.getMaxHeight());

        checks.equal("generated summit", Material.SNOW_BLOCK, this.world.getBlockAt(0, MountainGenerator.SUMMIT, 0).getType());
        checks.equal("air above the summit", Material.AIR, this.world.getBlockAt(0, MountainGenerator.SUMMIT + 1, 0).getType());
        checks.equal("highest block on the summit", MountainGenerator.SUMMIT, this.world.getHighestBlockYAt(0, 0));
        checks.equal("highest block on the slope", MountainGenerator.surface(40, 25), this.world.getHighestBlockYAt(40, 25, HeightMap.MOTION_BLOCKING));
        checks.equal("highest block in the valley", MountainGenerator.LAND, this.world.getHighestBlockYAt(X, Z));

        this.blocks(checks);
        this.blockEntities(checks);
        this.terrain(checks);
        this.commands(checks);
        this.reload(checks, () -> this.simulation(checks));
    }

    private void blocks(final Checks checks) {
        final Material before = this.at(0, 4096 + 100, 0).getType();
        for (final int y : ALTITUDES) {
            this.at(0, y, 0).setType(Material.DIAMOND_BLOCK);
        }
        for (final int y : ALTITUDES) {
            checks.equal("block at Y " + y, Material.DIAMOND_BLOCK, this.at(0, y, 0).getType());
        }
        // 12 bits of Y repeat every 4096 blocks
        this.at(1, 100, 0).setType(Material.EMERALD_BLOCK);
        checks.equal("no copy 4096 blocks higher", before, this.at(1, 4096 + 100, 0).getType());
        checks.equal("no copy 8192 blocks higher", before, this.at(1, 8192 + 100, 0).getType());

        for (final int y : new int[] {-65, 10240, 20000}) {
            this.at(0, y, 0).setType(Material.DIAMOND_BLOCK);
            checks.that("nothing can be placed at Y " + y, this.at(0, y, 0).getType().isAir(), this.at(0, y, 0).getType().toString());
        }
        checks.equal("highest block of the column", 10239, this.world.getHighestBlockYAt(X, Z));

        final Biome natural = this.world.getBiome(X, 8848 - 4096, Z);
        final Biome changed = natural == Biome.CHERRY_GROVE ? Biome.DESERT : Biome.CHERRY_GROVE;
        this.world.setBiome(X, 8848, Z, changed);
        checks.equal("biome at the summit", changed, this.world.getBiome(X, 8848, Z));
        checks.equal("biome 4096 blocks lower", natural, this.world.getBiome(X, 8848 - 4096, Z));
        this.world.setBiome(X, 8848, Z, Biome.FROZEN_PEAKS);
    }

    private void blockEntities(final Checks checks) {
        this.at(3, 8848, 0).setType(Material.CHEST);
        final Chest chest = (Chest) this.at(3, 8848, 0).getState();
        chest.getBlockInventory().setItem(13, new ItemStack(Material.SPYGLASS));
        checks.equal("chest location", 8848, chest.getY());

        this.at(4, 10001, 0).setType(Material.STONE);
        this.at(4, 10002, 0).setType(Material.OAK_SIGN);
        final Sign sign = (Sign) this.at(4, 10002, 0).getState();
        sign.getSide(Side.FRONT).line(0, Component.text("Y 10002"));
        checks.that("sign is updated", sign.update(), sign.getLocation().toVector().toString());
        this.checkBlockEntities(checks, "now");
    }

    private void checkBlockEntities(final Checks checks, final String when) {
        final ItemStack stack = this.at(3, 8848, 0).getState() instanceof final Chest chest ? chest.getBlockInventory().getItem(13) : null;
        checks.equal("chest content " + when, Material.SPYGLASS, stack == null ? null : stack.getType());
        checks.equal("sign text " + when, Component.text("Y 10002"), this.at(4, 10002, 0).getState() instanceof final Sign sign ? sign.getSide(Side.FRONT).line(0) : null);
    }

    private void terrain(final Checks checks) {
        final ChunkSnapshot snapshot = this.at(0, 0, 0).getChunk().getChunkSnapshot(true, true, false);
        checks.equal("snapshot at the summit", Material.DIAMOND_BLOCK, snapshot.getBlockType(X & 15, 8848, Z & 15));
        checks.equal("snapshot at the top", Material.DIAMOND_BLOCK, snapshot.getBlockType(X & 15, 10239, Z & 15));
        checks.equal("snapshot heightmap", 10239, snapshot.getHighestBlockYAt(X & 15, Z & 15));

        final RayTraceResult hit = this.world.rayTraceBlocks(new Location(this.world, 0.5, 10200, 0.5), new Vector(0, -1, 0), 3000);
        checks.equal("ray from the sky hits the summit", MountainGenerator.SUMMIT, hit == null || hit.getHitBlock() == null ? null : hit.getHitBlock().getY());
    }

    private void commands(final Checks checks) {
        final String in = "execute in " + this.world.getKey() + " run ";
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), in + "setblock " + (X + 6) + " 8848 " + Z + " minecraft:gold_block");
        checks.equal("/setblock at the summit", Material.GOLD_BLOCK, this.at(6, 8848, 0).getType());
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), in + "fill " + (X + 6) + " 9990 " + Z + " " + (X + 7) + " 10010 " + (Z + 1) + " minecraft:iron_block");
        checks.equal("/fill reaches Y 10001", Material.IRON_BLOCK, this.at(7, 10001, 1).getType());
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), in + "clone " + (X + 6) + " 8848 " + Z + " " + (X + 6) + " 8848 " + Z + " " + (X + 6) + " 64 " + Z);
        checks.equal("/clone from the summit to the valley", Material.GOLD_BLOCK, this.at(6, 64, 0).getType());
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), in + "setblock " + (X + 6) + " 10240 " + Z + " minecraft:gold_block");
        checks.that("/setblock above the world is refused", this.at(6, 10240, 0).getType().isAir(), "Y 10240");
    }

    // Saves the chunk, drops it from memory and reads it again
    private void reload(final Checks checks, final Runnable next) {
        final Chunk chunk = this.at(0, 0, 0).getChunk();
        final int chunkX = chunk.getX();
        final int chunkZ = chunk.getZ();
        // Only a request, the chunk system decides when
        chunk.unload(true);
        this.later(100, () -> {
            checks.that("chunk is unloaded", !this.world.isChunkLoaded(chunkX, chunkZ), chunkX + ", " + chunkZ);
            this.checkSaved(checks, "after a reload");
            next.run();
        });
    }

    private void checkSaved(final Checks checks, final String when) {
        for (final int y : ALTITUDES) {
            checks.equal("block at Y " + y + " " + when, Material.DIAMOND_BLOCK, this.at(0, y, 0).getType());
        }
        checks.equal("air next to the summit " + when, Material.AIR, this.at(2, 8848, 0).getType());
        checks.equal("highest block " + when, 10239, this.world.getHighestBlockYAt(X, Z));
        checks.equal("biome at the summit " + when, Biome.FROZEN_PEAKS, this.world.getBiome(X, 8848, Z));
        checks.equal("biome of saved air " + when, this.world.getBiome(X, 300, Z), this.world.getBiome(X, 6000, Z));
        this.checkBlockEntities(checks, when);
    }

    // Things that happen on their own: gravity, light, water and mobs
    private void simulation(final Checks checks) {
        this.world.addPluginChunkTicket(X >> 4, Z >> 4, this.plugin);
        for (int x = -8; x < 8; x++) {
            for (int z = -8; z < 8; z++) {
                this.at(x, PLATFORM, z).setType(Material.SMOOTH_STONE);
            }
        }
        final Location above = this.at(-4, PLATFORM + 5, -4).getLocation().add(0.5, 0, 0.5);
        final Item item = this.world.dropItem(above, new ItemStack(Material.EMERALD));
        final Pig pig = this.world.spawn(this.at(-2, PLATFORM + 3, 3).getLocation().add(0.5, 0, 0.5), Pig.class);
        final ArmorStand stand = this.world.spawn(this.at(5, PLATFORM + 1, 5).getLocation().add(0.5, 0, 0.5), ArmorStand.class, entity -> {
            entity.customName(Component.text(ENTITY_NAME));
            entity.setPersistent(true);
        });
        this.at(-6, PLATFORM + 10, 6).setType(Material.SAND);
        this.at(-6, PLATFORM + 3, 2).setType(Material.WATER);
        this.at(-6, PLATFORM + 1, -6).setType(Material.GLOWSTONE);
        this.world.addPluginChunkTicket(0, 0, this.plugin);

        this.later(100, () -> {
            checks.that("item lands on the platform", item.isOnGround() && item.getLocation().getBlockY() == PLATFORM + 1, item.getLocation().toVector() + "");
            checks.that("pig lands on the platform", pig.isOnGround() && pig.getLocation().getBlockY() == PLATFORM + 1, pig.getLocation().toVector() + ", health " + pig.getHealth());
            checks.that("armor stand stays", stand.isValid() && stand.getLocation().getBlockY() == PLATFORM + 1, stand.getLocation().toVector() + "");
            checks.equal("sand falls on the platform", Material.SAND, this.at(-6, PLATFORM + 1, 6).getType());
            checks.equal("water reaches the platform", Material.WATER, this.at(-6, PLATFORM + 1, 2).getType());
            checks.that("lamp lights its surroundings", this.at(-6, PLATFORM + 1, -5).getLightFromBlocks() == 14, "light " + this.at(-6, PLATFORM + 1, -5).getLightFromBlocks());
            checks.that("daylight above the platform", this.at(3, PLATFORM + 1, 5).getLightFromSky() == 15, "light " + this.at(3, PLATFORM + 1, 5).getLightFromSky());
            checks.that("shadow below the platform", this.at(4, PLATFORM - 1, 4).getLightFromSky() < 15, "light " + this.at(4, PLATFORM - 1, 4).getLightFromSky());
            checks.equal("no light inside the mountain", (byte) 0, this.world.getBlockAt(5, 4000, 5).getLightFromSky());

            final double before = pig.getLocation().getX();
            final boolean path = pig.getPathfinder().moveTo(this.at(5, PLATFORM + 1, 3).getLocation(), 1.0);
            this.world.createExplosion(this.at(6, PLATFORM + 1, -6).getLocation(), 3.0f, false, true);
            this.later(60, () -> {
                checks.that("pig walks at this altitude", path && pig.getLocation().getX() > before + 1.0, before + " to " + pig.getLocation().getX());
                checks.equal("explosion breaks the platform", Material.AIR, this.at(6, PLATFORM, -6).getType());
                checks.that("events have true altitudes", this.events.contains("spawn PIG " + (PLATFORM + 3)) && this.events.contains("change SAND " + (PLATFORM + 1))
                    && this.events.contains("explode " + (PLATFORM + 1) + " true"), this.events.toString());
                this.world.save();
                checks.done();
            });
        });
    }

    void second() {
        final Checks checks = new Checks(this.plugin.getLogger(), "second");
        checks.equal("tall world has its height after a restart", 10240, this.world.getMaxHeight());
        this.checkSaved(checks, "after a restart");
        checks.equal("generated summit after a restart", MountainGenerator.SUMMIT, this.world.getHighestBlockYAt(0, 0));
        checks.equal("platform after a restart", Material.SMOOTH_STONE, this.at(0, PLATFORM, 0).getType());
        this.world.addPluginChunkTicket(X >> 4, Z >> 4, this.plugin);
        this.later(60, () -> {
            final List<Entity> stands = new ArrayList<>(this.world.getNearbyEntities(this.at(5, PLATFORM + 1, 5).getLocation(), 2, 2, 2, entity -> entity instanceof ArmorStand));
            checks.that("armor stand is still there after a restart", stands.size() == 1 && Component.text(ENTITY_NAME).equals(stands.getFirst().customName()), stands.size() + " found");
            checks.equal("lamp light after a restart", (byte) 14, this.at(-6, PLATFORM + 1, -5).getLightFromBlocks());
            checks.equal("daylight after a restart", (byte) 15, this.at(3, PLATFORM + 1, 5).getLightFromSky());
            checks.done();
        });
    }

    @EventHandler
    public void onItem(final ItemSpawnEvent event) {
        if (event.getLocation().getWorld() == this.world) {
            this.events.add("item " + event.getLocation().getBlockY());
        }
    }
}
