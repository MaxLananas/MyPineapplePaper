package io.github.maxlananas.pineapple.integration;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Puts the simulated players of {@code Bots.java} next to the mountain, and reports where they end up.
 */
final class BotScene implements Listener {

    // Both have to match Bots.java
    private static final String PREFIX = "Bot";
    private static final double START = 1500.0;
    // Outside of the mountain, but close enough to see its slopes
    private static final double RADIUS = 180.0;
    private static final int PLACES = 24;

    private final JavaPlugin plugin;
    private double slowestAverage;
    private long slowestTick;

    BotScene(final JavaPlugin plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, this::measure, 100, 20);
    }

    private void measure() {
        if (Bukkit.getOnlinePlayers().size() < 2) {
            return;
        }
        this.slowestAverage = Math.max(this.slowestAverage, Bukkit.getAverageTickTime());
        for (final long nanos : Bukkit.getTickTimes()) {
            this.slowestTick = Math.max(this.slowestTick, nanos / 1_000_000L);
        }
    }

    @EventHandler
    public void onJoin(final PlayerJoinEvent event) {
        final Player player = event.getPlayer();
        final World tall = Bukkit.getWorld(HeightTestPlugin.TALL_WORLD);
        if (!player.getName().matches(PREFIX + "\\d+") || tall == null) {
            return;
        }
        final double angle = 2.0 * Math.PI * Integer.parseInt(player.getName().substring(PREFIX.length())) / PLACES;
        Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
            player.setGameMode(GameMode.CREATIVE);
            player.teleport(new Location(tall, Math.floor(RADIUS * Math.cos(angle)) + 0.5, START, Math.floor(RADIUS * Math.sin(angle)) + 0.5));
            player.setAllowFlight(true);
            player.setFlying(true);
        }, 40);
    }

    void report() {
        for (final Player player : Bukkit.getOnlinePlayers()) {
            this.plugin.getLogger().info("BOT " + player.getName() + " y=" + player.getLocation().getY() + " world=" + player.getWorld().getName());
        }
        this.plugin.getLogger().info("INFO LOAD players=" + Bukkit.getOnlinePlayers().size() + " slowestAverageTick=" + Math.round(this.slowestAverage * 10.0) / 10.0 + "ms slowestTick=" + this.slowestTick + "ms");
        this.plugin.getLogger().info("DONE bots passed=0 failed=0");
    }
}
