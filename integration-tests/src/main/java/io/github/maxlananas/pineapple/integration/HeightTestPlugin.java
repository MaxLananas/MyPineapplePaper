package io.github.maxlananas.pineapple.integration;

import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;

/**
 * Runs the checks on request, so that a script can restart the server in between.
 */
public final class HeightTestPlugin extends JavaPlugin {

    static final String TALL_WORLD = "everest";

    private @Nullable World tallWorld;
    private @Nullable BotScene bots;

    @Override
    public void onEnable() {
        try {
            this.tallWorld = new WorldCreator(TALL_WORLD).seed(MountainGenerator.SUMMIT).generator(new MountainGenerator()).createWorld();
            this.getLogger().info("READY");
        } catch (final IllegalStateException ex) {
            // Expected when the script takes the height away from the world
            this.getLogger().severe("REFUSED " + ex.getMessage());
        }
        this.getServer().getPluginManager().registerEvents(new ClientScene(this), this);
        this.bots = new BotScene(this);
        this.getServer().getPluginManager().registerEvents(this.bots, this);
    }

    @Override
    public boolean onCommand(final CommandSender sender, final Command command, final String label, final String[] args) {
        final World world = this.tallWorld;
        if (args.length != 1 || world == null) {
            return false;
        }
        final Runnable phase = switch (args[0]) {
            case "first" -> () -> new ServerChecks(this, world).first();
            case "second" -> () -> new ServerChecks(this, world).second();
            case "memory" -> () -> new MemoryReport(this).run();
            case "bots" -> this.bots::report;
            default -> null;
        };
        if (phase == null) {
            return false;
        }
        // Commands that are run by another command wait until that one is done, and some checks run commands
        this.getServer().getScheduler().runTask(this, phase);
        return true;
    }
}
