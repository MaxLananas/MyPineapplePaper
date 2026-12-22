package io.github.maxlananas.pineapple.height;

import io.netty.channel.Channel;
import io.netty.util.AttributeKey;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The windows of one connection.
 *
 * <p>A window cannot change at the same time for everyone involved: packets written before the move still have to use
 * the old one, and so do packets the client sent before it heard of the move. Each move is therefore announced with a
 * harmless teleport by the difference between both windows. The encoder switches when it writes that teleport, and the
 * decoder when it reads the client's confirmation.</p>
 */
public final class ClientHeights {

    private static final AttributeKey<ClientHeights> KEY = AttributeKey.valueOf("pineapple:heights");
    // Everything stays as it is on the client, apart from the change that is sent
    private static final Set<Relative> KEEP_EVERYTHING = EnumSet.complementOf(EnumSet.of(Relative.ROTATE_DELTA));

    // Empty means that the client is in a world that needs no window
    private final Map<Integer, Optional<HeightWindow>> announced = new ConcurrentHashMap<>();
    // Only touched by the main thread
    private @Nullable HeightWindow current;
    private int lastId;
    // Only touched by the event loop of the connection
    private @Nullable HeightWindow outbound;
    private @Nullable HeightWindow inbound;

    private ClientHeights() {
    }

    /**
     * Gets the windows of a connection.
     *
     * @param channel the channel of the connection
     * @return the windows
     */
    public static ClientHeights of(final Channel channel) {
        final ClientHeights existing = channel.attr(KEY).get();
        if (existing != null) {
            return existing;
        }
        final ClientHeights created = new ClientHeights();
        final ClientHeights raced = channel.attr(KEY).setIfAbsent(created);
        return raced == null ? created : raced;
    }

    static @Nullable ClientHeights ifPresent(final Channel channel) {
        return channel.attr(KEY).get();
    }

    /**
     * The window for everything the server sends from now on.
     *
     * @return the window, or {@code null} if the client is in a world that needs none
     */
    public @Nullable HeightWindow current() {
        return this.current;
    }

    /**
     * Changes the window.
     *
     * @param next  the new window, or {@code null} for a world that needs none
     * @param shift how far the player has to move on the client to stay at the same altitude
     * @return the packet that tells the client, to be sent before anything that uses the new window
     */
    public ClientboundPlayerPositionPacket announce(final @Nullable HeightWindow next, final double shift) {
        // The server counts its own teleports upwards from 0
        final int id = --this.lastId;
        this.announced.put(id, Optional.ofNullable(next));
        this.current = next;
        return new ClientboundPlayerPositionPacket(id, new PositionMoveRotation(new Vec3(0.0, shift, 0.0), Vec3.ZERO, 0.0F, 0.0F), KEEP_EVERYTHING);
    }

    @Nullable HeightWindow outbound() {
        return this.outbound;
    }

    @Nullable HeightWindow inbound() {
        return this.inbound;
    }

    void written(final int teleportId) {
        final Optional<HeightWindow> window = this.announced.get(teleportId);
        if (window != null) {
            this.outbound = window.orElse(null);
        }
    }

    void confirmed(final int teleportId) {
        final Optional<HeightWindow> window = this.announced.remove(teleportId);
        if (window != null) {
            this.inbound = window.orElse(null);
        }
    }
}
