package io.github.maxlananas.pineapple.integration;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

/**
 * Leads a real client through a tall world. A script takes pictures and presses keys whenever this asks for it.
 */
final class ClientScene implements Listener {

    private static final String CLIENT = "Climber";
    private static final int SUMMIT = MountainGenerator.SUMMIT;
    private static final int HIGH = 10001;

    private record Step(String name, int ticks, Runnable action) {
    }

    private final JavaPlugin plugin;
    private final Deque<Step> steps = new ArrayDeque<>();
    private final List<Integer> broken = new ArrayList<>();
    private final List<Integer> placed = new ArrayList<>();
    private final List<Integer> opened = new ArrayList<>();
    private int joins;
    private double lastY;
    private double largestStep;
    private int moves;
    private Checks checks;

    ClientScene(final JavaPlugin plugin) {
        this.plugin = plugin;
        this.checks = new Checks(plugin.getLogger(), "client");
    }

    private static boolean isClient(final HumanEntity player) {
        return player.getName().equals(CLIENT);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onMove(final PlayerMoveEvent event) {
        if (isClient(event.getPlayer())) {
            final double y = event.getTo().getY();
            this.largestStep = Math.max(this.largestStep, Math.abs(y - this.lastY));
            this.lastY = y;
            this.moves++;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBreak(final BlockBreakEvent event) {
        if (isClient(event.getPlayer())) {
            this.broken.add(event.getBlock().getY());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlace(final BlockPlaceEvent event) {
        if (isClient(event.getPlayer())) {
            this.placed.add(event.getBlock().getY());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onOpen(final InventoryOpenEvent event) {
        if (isClient(event.getPlayer()) && event.getInventory().getLocation() != null) {
            this.opened.add(event.getInventory().getLocation().getBlockY());
        }
    }

    @EventHandler
    public void onJoin(final PlayerJoinEvent event) {
        if (!isClient(event.getPlayer())) {
            return;
        }
        final World tall = Bukkit.getWorld(HeightTestPlugin.TALL_WORLD);
        this.joins++;
        this.plugin.getLogger().info("CLIENT joined " + this.joins + " at " + event.getPlayer().getLocation().toVector());
        if (this.joins == 1) {
            this.plan(event.getPlayer(), tall);
        } else {
            this.checks = new Checks(this.plugin.getLogger(), "rejoin");
            final Location location = event.getPlayer().getLocation();
            this.checks.that("player is back where it left", location.getWorld() == tall && location.getBlockY() == SUMMIT + 1, location.toVector() + " in " + location.getWorld().getName());
            this.steps.add(new Step("rejoin", 240, () -> this.shot("rejoin")));
            this.steps.add(new Step("rejoin end", 100, () -> {
                this.checks.that("player still stands on the summit", event.getPlayer().getLocation().getBlockY() == SUMMIT + 1, event.getPlayer().getLocation().toVector() + "");
                this.checks.done();
            }));
        }
        this.next();
    }

    private void next() {
        final Step step = this.steps.poll();
        if (step != null) {
            this.plugin.getLogger().info("STEP " + step.name());
            step.action().run();
            Bukkit.getScheduler().runTaskLater(this.plugin, this::next, step.ticks());
        }
    }

    // Leaves the client some time to draw everything first
    private void shot(final String name) {
        Bukkit.getScheduler().runTaskLater(this.plugin, () -> this.plugin.getLogger().info("SHOT " + name), 200);
    }

    private void input(final String keys) {
        this.plugin.getLogger().info("INPUT " + keys);
    }

    private void plan(final Player player, final World tall) {
        tall.setTime(6000);
        Bukkit.getWorlds().getFirst().setTime(6000);
        final Block platform = (x, z) -> tall.getBlockAt(x, HIGH - 1, z).setType((x + z & 1) == 0 ? Material.DIAMOND_BLOCK : Material.GOLD_BLOCK);
        for (int x = -6; x <= 6; x++) {
            for (int z = 294; z <= 306; z++) {
                platform.set(x, z);
            }
        }
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                tall.getBlockAt(x, SUMMIT, z).setType(Material.SNOW_BLOCK);
                for (int y = SUMMIT + 1; y < SUMMIT + 6; y++) {
                    tall.getBlockAt(x, y, z).setType(Material.AIR);
                }
            }
        }
        tall.getBlockAt(0, SUMMIT + 1, 3).setType(Material.CHEST);

        this.steps.add(new Step("normal world", 280, () -> {
            player.setGameMode(GameMode.CREATIVE);
            this.checks.that("player starts in the normal world", player.getWorld() == Bukkit.getWorlds().getFirst(), player.getWorld().getName());
            this.shot("normal-world");
        }));
        this.steps.add(new Step("valley", 280, () -> {
            player.teleport(new Location(tall, 122.5, MountainGenerator.LAND + 1, 122.5, 135.0f, -35.0f));
            this.shot("valley");
        }));
        this.steps.add(new Step("summit", 280, () -> {
            this.checks.equal("player stood in the valley", MountainGenerator.LAND + 1, player.getLocation().getBlockY());
            player.teleport(new Location(tall, 0.5, SUMMIT + 1, -2.5, 180.0f, 45.0f));
            this.shot("summit");
        }));
        this.steps.add(new Step("break", 60, () -> {
            this.checks.equal("player stands on the summit", SUMMIT + 1, player.getLocation().getBlockY());
            // Straight down on the block under the feet of the neighbouring column
            player.teleport(new Location(tall, 0.5, SUMMIT + 1, -0.5, 0.0f, 60.0f));
            Bukkit.getScheduler().runTaskLater(this.plugin, () -> this.input("break"), 40);
        }));
        this.steps.add(new Step("place", 60, () -> {
            this.checks.that("client breaks a block on the summit", this.broken.contains(SUMMIT), "broken at " + this.broken);
            player.getInventory().setItemInMainHand(new ItemStack(Material.REDSTONE_BLOCK));
            Bukkit.getScheduler().runTaskLater(this.plugin, () -> this.input("use"), 40);
        }));
        this.steps.add(new Step("open", 60, () -> {
            this.checks.that("client places a block on the summit", this.placed.stream().anyMatch(y -> y >= SUMMIT - 1 && y <= SUMMIT + 1), "placed at " + this.placed);
            player.getInventory().clear();
            player.teleport(new Location(tall, 0.5, SUMMIT + 1, 1.0, 0.0f, 40.0f));
            Bukkit.getScheduler().runTaskLater(this.plugin, () -> this.input("use"), 40);
        }));
        this.steps.add(new Step("walk", 100, () -> {
            this.checks.that("client opens a chest on the summit", this.opened.contains(SUMMIT + 1), "opened at " + this.opened);
            player.closeInventory();
            player.teleport(new Location(tall, -3.5, HIGH, 300.5, -90.0f, 20.0f));
            Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
                this.moves = 0;
                this.input("walk");
            }, 60);
        }));
        this.steps.add(new Step("high", 280, () -> {
            final Location location = player.getLocation();
            this.checks.that("client walks at Y " + HIGH, this.moves > 0 && location.getX() > -3.0 && location.getBlockY() == HIGH, this.moves + " moves, now at " + location.toVector());
            this.shot("y10001");
        }));
        this.steps.add(new Step("fall", 160, () -> {
            player.setGameMode(GameMode.SURVIVAL);
            player.teleport(new Location(tall, 0.5, HIGH + 12, 300.5, 0.0f, 30.0f));
            this.moves = 0;
        }));
        this.steps.add(new Step("climb", 700, () -> {
            this.checks.that("client falls and lands at Y " + HIGH, player.getLocation().getY() == HIGH && player.getHealth() < 20.0 && !player.isDead(), player.getLocation().toVector() + ", health " + player.getHealth() + ", " + this.moves + " moves");
            player.setGameMode(GameMode.CREATIVE);
            player.teleport(new Location(tall, 175.5, 1500.0, 0.5, 90.0f, 0.0f));
            player.setAllowFlight(true);
            player.setFlying(true);
            Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
                this.lastY = player.getLocation().getY();
                this.largestStep = 0.0;
                final BukkitTask[] task = new BukkitTask[1];
                task[0] = Bukkit.getScheduler().runTaskTimer(this.plugin, () -> {
                    if (player.getLocation().getY() >= 3000.0 || !player.isOnline()) {
                        task[0].cancel();
                        player.setVelocity(new Vector());
                        this.shot("after-climb");
                    } else {
                        player.setVelocity(new Vector(0.0, 4.0, 0.0));
                    }
                }, 0, 1);
            }, 100);
        }));
        this.steps.add(new Step("return", 200, () -> {
            // The window has moved twice on the way, which must not be visible in the movement
            this.checks.that("client climbs without a jump", player.getLocation().getY() > 2900.0 && this.largestStep < 30.0, "now at " + player.getLocation().getY() + ", largest step " + this.largestStep);
            player.teleport(new Location(tall, 0.5, SUMMIT + 1, -2.5, 180.0f, 45.0f));
        }));
        this.steps.add(new Step("end", 1, () -> {
            this.checks.equal("player is on the summit again", SUMMIT + 1, player.getLocation().getBlockY());
            this.checks.done();
        }));
    }

    @FunctionalInterface
    private interface Block {
        void set(int x, int z);
    }
}
