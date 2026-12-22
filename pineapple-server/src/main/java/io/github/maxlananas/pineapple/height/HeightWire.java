package io.github.maxlananas.pineapple.height;

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import java.util.EnumMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddTransientBlockPacket;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacketData;
import net.minecraft.network.protocol.game.ClientboundOpenSignEditorPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.PositionPath;
import net.minecraft.world.entity.PositionStep;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Converts between true altitudes and those of a client while packets are turned into bytes and back.
 *
 * <p>This happens inside the packet codecs, so the server, plugins and even packet objects only ever hold true
 * altitudes.</p>
 */
public final class HeightWire {

    /**
     * A Y coordinate.
     */
    public static final StreamCodec<ByteBuf, Double> ALTITUDE = ByteBufCodecs.DOUBLE.map(HeightWire::toWorld, HeightWire::toClient);
    /**
     * A position in the world, unlike a direction or a speed.
     */
    public static final StreamCodec<ByteBuf, Vec3> POSITION = Vec3.STREAM_CODEC.map(HeightWire::toWorld, HeightWire::toClient);
    /**
     * The id in the confirmation of a teleport. The position that follows already uses the new window.
     */
    public static final StreamCodec<ByteBuf, Integer> CONFIRMED_TELEPORT = ByteBufCodecs.VAR_INT.map(HeightWire::confirmTeleport, id -> id);

    // The connection a network thread is working for, only set while it encodes or decodes a packet
    private static final ThreadLocal<ClientHeights> CONNECTION = new ThreadLocal<>();
    // Servers without tall worlds skip all of this
    private static volatile boolean enabled;

    private HeightWire() {
    }

    static void enable() {
        enabled = true;
    }

    /**
     * Whether any world on this server needs windows.
     *
     * @return {@code true} if so
     */
    public static boolean isEnabled() {
        return enabled;
    }

    /**
     * Starts to encode a packet.
     *
     * @param channel the channel of the connection
     * @param packet  the packet
     */
    public static void beginEncode(final Channel channel, final Packet<?> packet) {
        if (!enabled) {
            return;
        }
        final ClientHeights heights = ClientHeights.ifPresent(channel);
        if (heights != null) {
            if (packet instanceof final ClientboundPlayerPositionPacket teleport && teleport.id() < 0) {
                heights.written(teleport.id());
            }
            CONNECTION.set(heights);
        }
    }

    /**
     * Starts to decode a packet.
     *
     * @param channel the channel of the connection
     */
    public static void beginDecode(final Channel channel) {
        if (!enabled) {
            return;
        }
        final ClientHeights heights = ClientHeights.ifPresent(channel);
        if (heights != null) {
            CONNECTION.set(heights);
        }
    }

    /**
     * Finishes what {@link #beginEncode(Channel, Packet)} or {@link #beginDecode(Channel)} started.
     */
    public static void end() {
        if (enabled) {
            CONNECTION.set(null);
        }
    }

    private static @Nullable HeightWindow outbound() {
        if (!enabled) {
            return null;
        }
        final ClientHeights heights = CONNECTION.get();
        return heights == null ? null : heights.outbound();
    }

    private static @Nullable HeightWindow inbound() {
        if (!enabled) {
            return null;
        }
        final ClientHeights heights = CONNECTION.get();
        return heights == null ? null : heights.inbound();
    }

    private static int confirmTeleport(final int id) {
        if (enabled && id < 0) {
            final ClientHeights heights = CONNECTION.get();
            if (heights != null) {
                heights.confirmed(id);
            }
        }
        return id;
    }

    /**
     * Whether a packet changes blocks the client has no place for. Such a packet must not be sent: a block position only
     * has 12 bits for Y, so the client would apply it somewhere else.
     *
     * @param channel the channel of the connection
     * @param message the packet
     * @return {@code true} if the packet has to be dropped
     */
    public static boolean isHidden(final Channel channel, final Object message) {
        if (!enabled) {
            return false;
        }
        final ClientHeights heights = ClientHeights.ifPresent(channel);
        final HeightWindow window = heights == null ? null : heights.outbound();
        if (window == null) {
            return false;
        }
        return switch (message) {
            case final ClientboundBlockUpdatePacket packet -> !window.showsBlock(packet.getPos().getY());
            case final ClientboundSectionBlocksUpdatePacket packet -> !window.showsBlock(packet.sectionPos.minBlockY());
            case final ClientboundBlockEntityDataPacket packet -> !window.showsBlock(packet.getPos().getY());
            case final ClientboundBlockEventPacket packet -> !window.showsBlock(packet.getPos().getY());
            case final ClientboundBlockDestructionPacket packet -> !window.showsBlock(packet.getPos().getY());
            case final ClientboundAddTransientBlockPacket packet -> !window.showsBlock(packet.getPos().getY());
            case final ClientboundOpenSignEditorPacket packet -> !window.showsBlock(packet.pos().getY());
            case final ClientboundLevelEventPacket packet -> !packet.isGlobalEvent() && !window.showsBlock(packet.getPos().getY());
            default -> false;
        };
    }

    /**
     * Converts a true altitude to the client's.
     *
     * @param y the true altitude
     * @return the client's Y
     */
    public static double toClient(final double y) {
        final HeightWindow window = outbound();
        return window == null ? y : window.toClient(y);
    }

    /**
     * Converts the client's Y to the true altitude.
     *
     * @param y the client's Y
     * @return the true altitude
     */
    public static double toWorld(final double y) {
        final HeightWindow window = inbound();
        return window == null ? y : window.toWorld(y);
    }

    private static Vec3 toClient(final Vec3 position) {
        final HeightWindow window = outbound();
        return window == null ? position : new Vec3(position.x, window.toClient(position.y), position.z);
    }

    private static Vec3 toWorld(final Vec3 position) {
        final HeightWindow window = inbound();
        return window == null ? position : new Vec3(position.x, window.toWorld(position.y), position.z);
    }

    /**
     * Converts the way an entity takes to the client's.
     *
     * @param path the true positions
     * @return the client's positions
     */
    public static PositionPath toClient(final PositionPath path) {
        if (outbound() == null) {
            return path;
        }
        return switch (path) {
            case PositionPath.Linear(final Vec3 end) -> PositionPath.of(toClient(end));
            case final PositionPath.Stepped stepped -> PositionPath.stepped(stepped.steps().stream().map(step -> new PositionStep(toClient(step.position()), step.tickOffset())).toList());
        };
    }

    /**
     * Converts the position of a block to the client's.
     *
     * @param pos the true position
     * @return the client's position
     */
    public static BlockPos toClient(final BlockPos pos) {
        final HeightWindow window = outbound();
        return window == null || window.offset() == 0 && window.showsBlock(pos.getY()) ? pos : new BlockPos(pos.getX(), window.toClientBlock(pos.getY()), pos.getZ());
    }

    /**
     * Converts the client's position of a block to the true one.
     *
     * @param pos the client's position
     * @return the true position
     */
    public static BlockPos toWorld(final BlockPos pos) {
        final HeightWindow window = inbound();
        return window == null || window.offset() == 0 ? pos : new BlockPos(pos.getX(), window.toWorldBlock(pos.getY()), pos.getZ());
    }

    /**
     * Converts the position of a chunk section to the client's.
     *
     * @param pos the true position
     * @return the client's position
     */
    public static SectionPos toClient(final SectionPos pos) {
        final HeightWindow window = outbound();
        return window == null || window.offset() == 0 ? pos : SectionPos.of(pos.x(), pos.y() - window.sectionOffset(), pos.z());
    }

    /**
     * Converts the Y of a sound, which is sent in eighths of a block.
     *
     * @param y the true altitude, times 8
     * @return the client's Y, times 8
     */
    public static int soundToClient(final int y) {
        final HeightWindow window = outbound();
        return window == null ? y : y - (window.offset() << 3);
    }

    /**
     * Converts a teleport of the player, unless it is relative to where the client already is.
     *
     * @param packet the packet with true altitudes
     * @return the packet for the client
     */
    public static ClientboundPlayerPositionPacket toClient(final ClientboundPlayerPositionPacket packet) {
        final HeightWindow window = outbound();
        if (window == null || packet.relatives().contains(Relative.Y)) {
            return packet;
        }
        return new ClientboundPlayerPositionPacket(packet.id(), shift(packet.change(), window), packet.relatives());
    }

    /**
     * Converts a teleport of an entity, unless it is relative to where the client already has it.
     *
     * @param packet the packet with true altitudes
     * @return the packet for the client
     */
    public static ClientboundTeleportEntityPacket toClient(final ClientboundTeleportEntityPacket packet) {
        final HeightWindow window = outbound();
        if (window == null || packet.relatives().contains(Relative.Y)) {
            return packet;
        }
        return new ClientboundTeleportEntityPacket(packet.id(), shift(packet.change(), window), packet.relatives(), packet.onGround());
    }

    private static PositionMoveRotation shift(final PositionMoveRotation change, final HeightWindow window) {
        final Vec3 position = change.position();
        return new PositionMoveRotation(new Vec3(position.x, window.toClient(position.y), position.z), change.deltaMovement(), change.yRot(), change.xRot());
    }

    /**
     * Whether the client has a place for a block of a chunk that is being sent.
     *
     * @param y the true altitude of the block
     * @return {@code true} if the block has to be sent
     */
    public static boolean isShown(final int y) {
        final HeightWindow window = outbound();
        return window == null || window.showsBlock(y);
    }

    /**
     * Picks the heightmaps for the client's part of a chunk.
     *
     * @param heightmaps the heightmaps of the whole chunk
     * @return the heightmaps for the client
     */
    public static Map<Heightmap.Types, long[]> heightmapsToClient(final Map<Heightmap.Types, long[]> heightmaps) {
        final HeightWindow window = outbound();
        if (window == null) {
            return heightmaps;
        }
        final Map<Heightmap.Types, long[]> result = new EnumMap<>(Heightmap.Types.class);
        heightmaps.forEach((type, heights) -> result.put(type, WindowSlicer.heightmap(heights, window)));
        return result;
    }

    /**
     * Picks the sections for the client's part of a chunk.
     *
     * @param sections the network form of all sections
     * @return the network form of the sections for the client
     */
    public static byte[] sectionsToClient(final byte[] sections) {
        final HeightWindow window = outbound();
        return window == null ? sections : WindowSlicer.sections(sections, window);
    }

    /**
     * Picks the biomes for the client's part of a chunk.
     *
     * @param biomes the network form of the biomes of all sections
     * @return the network form of the biomes for the client
     */
    public static byte[] biomesToClient(final byte[] biomes) {
        final HeightWindow window = outbound();
        return window == null ? biomes : WindowSlicer.biomes(biomes, window);
    }

    /**
     * Picks the light for the client's part of a chunk.
     *
     * @param light the light of the whole chunk
     * @return the light for the client
     */
    public static ClientboundLightUpdatePacketData chunkLightToClient(final ClientboundLightUpdatePacketData light) {
        return lightToClient(light, true);
    }

    /**
     * Picks the changed light the client has a place for.
     *
     * @param light the changes in the whole chunk
     * @return the changes for the client
     */
    public static ClientboundLightUpdatePacketData lightUpdateToClient(final ClientboundLightUpdatePacketData light) {
        return lightToClient(light, false);
    }

    private static ClientboundLightUpdatePacketData lightToClient(final ClientboundLightUpdatePacketData light, final boolean wholeChunk) {
        final HeightWindow window = outbound();
        if (window == null) {
            return light;
        }
        final WindowSlicer.Light sky = WindowSlicer.light(new WindowSlicer.Light(light.skyYMask(), light.emptySkyYMask(), light.skyUpdates()), window, wholeChunk);
        final WindowSlicer.Light block = WindowSlicer.light(new WindowSlicer.Light(light.blockYMask(), light.emptyBlockYMask(), light.blockUpdates()), window, false);
        return new ClientboundLightUpdatePacketData(sky.data(), block.data(), sky.empty(), block.empty(), sky.layers(), block.layers());
    }
}
