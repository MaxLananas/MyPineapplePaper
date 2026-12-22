package io.github.maxlananas.pineapple.height;

import ca.spottedleaf.moonrise.common.util.CoordinateUtils;
import ca.spottedleaf.moonrise.patches.chunk_system.level.ChunkSystemLevel;
import ca.spottedleaf.moonrise.patches.chunk_system.player.ChunkSystemServerPlayer;
import ca.spottedleaf.moonrise.patches.chunk_system.player.RegionizedPlayerChunkLoader;
import io.netty.channel.Channel;
import io.papermc.paper.event.packet.PlayerChunkLoadEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.waypoints.ServerWaypointManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.PositionPath;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.craftbukkit.CraftChunk;
import org.jspecify.annotations.Nullable;

/**
 * Moves the windows of players along with them.
 */
public final class PlayerWindows {

    // The client swaps these chunks at the same moment as its position, so nobody falls through the floor meanwhile
    private static final int INSTANT_CHUNK_RADIUS = 3;

    private PlayerWindows() {
    }

    /**
     * Checks the window of a player, and moves it if necessary. This has to be called before the player's position is sent.
     *
     * @param player the player
     */
    public static void update(final ServerPlayer player) {
        if (!HeightWire.isEnabled()) {
            return;
        }
        final Channel channel = player.connection.connection.channel;
        if (channel == null) {
            // Players of plugins without a real connection
            return;
        }
        final ClientHeights heights = ClientHeights.of(channel);
        final HeightWindow current = heights.current();
        final TallWorld world = player.level().pineapple$tallWorld;
        if (world == null) {
            if (current != null) {
                player.connection.send(heights.announce(null, 0.0));
            }
        } else if (current == null || current.world() != world) {
            // The client has nothing of this world yet
            player.connection.send(heights.announce(world.windowAt(player.getBlockY()), 0.0));
        } else {
            final HeightWindow next = world.follow(current, player.getBlockY());
            if (next != current) {
                move(player, heights, current, next);
            }
        }
    }

    /**
     * Suggests the coordinates a player looks at. Clients normally do this on their own, but do not know the true altitude.
     *
     * @param entity the entity that types a command
     * @param exact  whether to suggest a position instead of a block
     * @return the suggested coordinates
     */
    public static Collection<SharedSuggestionProvider.TextCoordinates> suggestCoordinates(final @Nullable Entity entity, final boolean exact) {
        if (entity instanceof final ServerPlayer player && player.pick(player.blockInteractionRange(), 1.0f, false) instanceof final BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            final Vec3 position = hit.getLocation();
            final BlockPos block = hit.getBlockPos();
            return Set.of(exact
                ? new SharedSuggestionProvider.TextCoordinates(format(position.x), format(position.y), format(position.z))
                : new SharedSuggestionProvider.TextCoordinates(Integer.toString(block.getX()), Integer.toString(block.getY()), Integer.toString(block.getZ())));
        }
        return Set.of(SharedSuggestionProvider.TextCoordinates.DEFAULT_GLOBAL);
    }

    private static String format(final double coordinate) {
        return String.format(Locale.ROOT, "%.2f", coordinate);
    }

    private static void move(final ServerPlayer player, final ClientHeights heights, final HeightWindow current, final HeightWindow next) {
        final ServerLevel level = player.level();
        final List<Packet<? super ClientGamePacketListener>> packets = new ArrayList<>();
        final List<LevelChunk> chunks = new ArrayList<>();

        final RegionizedPlayerChunkLoader.PlayerChunkLoaderData loader = ((ChunkSystemServerPlayer) player).moonrise$getChunkLoader();
        if (loader != null) {
            for (final long key : loader.pineapple$sendAgain(INSTANT_CHUNK_RADIUS)) {
                chunks.add(((ChunkSystemLevel) level).moonrise$getFullChunkIfLoaded(CoordinateUtils.getChunkX(key), CoordinateUtils.getChunkZ(key)));
            }
        }

        packets.add(heights.announce(next, current.offset() - next.offset()));
        for (final LevelChunk chunk : chunks) {
            packets.add(new ClientboundLevelChunkWithLightPacket(chunk, level.getLightEngine(), null, null, level.chunkPacketBlockController.shouldModify(player, chunk)));
        }
        for (final ChunkMap.TrackedEntity tracked : level.getChunkSource().chunkMap.entityMap.values()) {
            if (tracked.seenBy.contains(player.connection)) {
                addEntity(packets, tracked);
            }
        }
        if (player.isPassenger()) {
            // A client ignores the position of a vehicle it steers, unless it is told this way
            packets.add(ClientboundMoveVehiclePacket.fromEntity(player.getRootVehicle()));
        }
        player.connection.send(new MovePacket(packets));

        final ServerWaypointManager waypoints = level.getWaypointManager();
        if (waypoints.locatorBarEnabled) {
            waypoints.removePlayer(player);
            waypoints.addPlayer(player);
        }
        if (PlayerChunkLoadEvent.getHandlerList().getRegisteredListeners().length > 0) {
            // Plugins that show blocks to single players have to do so again
            for (final LevelChunk chunk : chunks) {
                new PlayerChunkLoadEvent(new CraftChunk(chunk), player.getBukkitEntity()).callEvent();
            }
        }
    }

    private static void addEntity(final List<Packet<? super ClientGamePacketListener>> packets, final ChunkMap.TrackedEntity tracked) {
        final Entity entity = tracked.serverEntity.entity;
        // Later movements are sent relative to this position
        final PositionPath position = PositionPath.of(tracked.serverEntity.getPositionBase());
        packets.add(new ClientboundEntityPositionSyncPacket(entity.getId(), position, entity.getYRot(), entity.getXRot(), entity.onGround()));

        final List<SynchedEntityData.DataValue<?>> data = entity.getEntityData().getNonDefaultValues();
        if (data != null) {
            final List<SynchedEntityData.DataValue<?>> positions = data.stream()
                .filter(value -> value.serializer() == EntityDataSerializers.BLOCK_POS || value.serializer() == EntityDataSerializers.OPTIONAL_BLOCK_POS)
                .toList();
            if (!positions.isEmpty()) {
                packets.add(new ClientboundSetEntityDataPacket(entity.getId(), positions));
            }
        }
    }

    /**
     * Everything that has to change on the client at the same moment.
     */
    private static final class MovePacket extends ClientboundBundlePacket {

        private MovePacket(final Iterable<Packet<? super ClientGamePacketListener>> packets) {
            super(packets);
        }

        @Override
        public boolean isReady() {
            // Chunks wait for Anti-Xray, and a bundle has to wait for its chunks
            for (final Packet<?> packet : this.subPackets()) {
                if (!packet.isReady()) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public @Nullable List<Packet<?>> getExtraPackets() {
            final List<Packet<?>> extra = new ArrayList<>();
            for (final Packet<?> packet : this.subPackets()) {
                final List<Packet<?>> packets = packet.getExtraPackets();
                if (packets != null) {
                    extra.addAll(packets);
                }
            }
            return extra.isEmpty() ? null : extra;
        }
    }
}
