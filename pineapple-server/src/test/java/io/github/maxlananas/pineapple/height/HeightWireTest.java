package io.github.maxlananas.pineapple.height;

import io.netty.buffer.ByteBuf;
import io.netty.channel.embedded.EmbeddedChannel;
import it.unimi.dsi.fastutil.shorts.Short2ObjectOpenHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.PacketDecoder;
import net.minecraft.network.PacketEncoder;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerGamePacketListener;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.PositionPath;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.VanillaFeature;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Sends packets through the real encoder and decoder. The other side has no window, just like a vanilla client.
 */
@VanillaFeature
class HeightWireTest {

    private static final TallWorld EVEREST = new TallWorld(new HeightRange(-64, 10239), TallWorld.MAX_VIEW_HEIGHT);
    private static final BlockPos SUMMIT = new BlockPos(-1234567, 8848, 7654321);
    private static final BlockState STONE = Blocks.STONE.defaultBlockState();

    private static final class Link {

        private final EmbeddedChannel server;
        private final EmbeddedChannel client;
        private final ClientHeights heights;

        private Link() {
            final ProtocolInfo<ClientGamePacketListener> clientbound = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(RegistryHelper.registryAccess()));
            final ProtocolInfo<ServerGamePacketListener> serverbound = GameProtocols.SERVERBOUND_TEMPLATE.bind(
                RegistryFriendlyByteBuf.decorator(RegistryHelper.registryAccess()),
                new GameProtocols.Context() {
                    @Override
                    public boolean hasInfiniteMaterials() {
                        return true;
                    }

                    @Override
                    public boolean canUseCommandBlocks() {
                        return true;
                    }
                }
            );
            this.server = new EmbeddedChannel(new PacketDecoder<>(serverbound), new PacketEncoder<>(clientbound));
            this.client = new EmbeddedChannel(new PacketDecoder<>(clientbound), new PacketEncoder<>(serverbound));
            this.heights = ClientHeights.of(this.server);
        }

        private @Nullable Packet<?> toClient(final Packet<?> packet) {
            return transfer(packet, this.server, this.client);
        }

        private Packet<?> toServer(final Packet<?> packet) {
            final Packet<?> received = transfer(packet, this.client, this.server);
            assertNotNull(received);
            return received;
        }

        private static @Nullable Packet<?> transfer(final Packet<?> packet, final EmbeddedChannel from, final EmbeddedChannel to) {
            from.writeOutbound(packet);
            from.checkException();
            final ByteBuf bytes = from.readOutbound();
            if (bytes == null) {
                return null;
            }
            to.writeInbound(bytes);
            to.checkException();
            return to.readInbound();
        }

        private void moveTo(final @Nullable HeightWindow window) {
            final ClientboundPlayerPositionPacket announced = assertInstanceOf(ClientboundPlayerPositionPacket.class, this.toClient(this.heights.announce(window, 0.0)));
            this.toServer(new ServerboundAcceptTeleportationPacket(announced.id(), 0.0, 0.0, 0.0, 0.0f, 0.0f));
        }
    }

    @BeforeAll
    static void enable() {
        HeightWire.enable();
    }

    @Test
    void worldsWithoutWindowAreNotTouched() {
        final Link link = new Link();
        for (final int y : new int[] {-2032, -64, 0, 319, 2031}) {
            final BlockPos pos = SUMMIT.atY(y);
            assertEquals(pos, assertInstanceOf(ClientboundBlockUpdatePacket.class, link.toClient(new ClientboundBlockUpdatePacket(pos, STONE))).getPos());
            assertEquals(pos, assertInstanceOf(ServerboundPlayerActionPacket.class, link.toServer(new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, pos, Direction.UP))).getPos());
        }
    }

    @Test
    void blockChangesArriveInsideTheClientsWorld() {
        final Link link = new Link();
        final HeightWindow window = EVEREST.windowAt(8848);
        link.moveTo(window);

        final BlockPos expected = SUMMIT.atY(8848 - window.offset());
        assertEquals(1024, expected.getY());
        assertEquals(expected, assertInstanceOf(ClientboundBlockUpdatePacket.class, link.toClient(new ClientboundBlockUpdatePacket(SUMMIT, STONE))).getPos());

        final Short2ObjectOpenHashMap<BlockState> changes = new Short2ObjectOpenHashMap<>();
        changes.put(SectionPos.sectionRelativePos(SUMMIT), STONE);
        final ClientboundSectionBlocksUpdatePacket section = assertInstanceOf(ClientboundSectionBlocksUpdatePacket.class, link.toClient(new ClientboundSectionBlocksUpdatePacket(SectionPos.of(SUMMIT), changes)));
        section.runUpdates((pos, state) -> {
            assertEquals(expected, pos);
            assertEquals(STONE, state);
        });
    }

    @Test
    void changesOutsideTheWindowAreNotSent() {
        final Link link = new Link();
        link.moveTo(EVEREST.windowAt(8848));
        final BlockPos valley = SUMMIT.atY(64);
        assertNull(link.toClient(new ClientboundBlockUpdatePacket(valley, STONE)));
        assertNull(link.toClient(new ClientboundSectionBlocksUpdatePacket(SectionPos.of(valley), new Short2ObjectOpenHashMap<>())));
        assertNull(link.toClient(new ClientboundLevelEventPacket(1000, valley, 0, false)));
        assertNotNull(link.toClient(new ClientboundLevelEventPacket(1023, valley, 0, true)), "sounds for the whole world are still heard");
        assertNotNull(link.toClient(new ClientboundBlockUpdatePacket(SUMMIT, STONE)));
    }

    @Test
    void positionsAndSoundsAreShifted() {
        final Link link = new Link();
        final HeightWindow window = EVEREST.windowAt(8848);
        link.moveTo(window);
        final double expected = 8848.5 - window.offset();

        final ClientboundAddEntityPacket entity = new ClientboundAddEntityPacket(7, UUID.randomUUID(), 1.5, 8848.5, -2.5, 0.0f, 0.0f, EntityTypes.PIG, 0, Vec3.ZERO, 0.0);
        assertEquals(expected, assertInstanceOf(ClientboundAddEntityPacket.class, link.toClient(entity)).getY());

        final ClientboundEntityPositionSyncPacket sync = new ClientboundEntityPositionSyncPacket(7, PositionPath.of(new Vec3(1.5, 8848.5, -2.5)), 0.0f, 0.0f, true);
        assertEquals(new Vec3(1.5, expected, -2.5), assertInstanceOf(ClientboundEntityPositionSyncPacket.class, link.toClient(sync)).position().endPosition());

        final ClientboundSoundPacket sound = new ClientboundSoundPacket(SoundEvents.NOTE_BLOCK_BELL, SoundSource.BLOCKS, 1.5, 8848.5, -2.5, 1.0f, 1.0f, 0L);
        assertEquals(expected, assertInstanceOf(ClientboundSoundPacket.class, link.toClient(sound)).getY());

        final PositionMoveRotation change = new PositionMoveRotation(new Vec3(0.0, 8848.5, 0.0), Vec3.ZERO, 0.0f, 0.0f);
        assertEquals(expected, assertInstanceOf(ClientboundPlayerPositionPacket.class, link.toClient(new ClientboundPlayerPositionPacket(1, change, Set.of()))).change().position().y);
        assertEquals(8848.5, assertInstanceOf(ClientboundPlayerPositionPacket.class, link.toClient(new ClientboundPlayerPositionPacket(2, change, Set.of(Relative.Y)))).change().position().y, "relative teleports are no altitudes");
    }

    @Test
    void whatTheClientDoesReachesTheTrueAltitude() {
        final Link link = new Link();
        final HeightWindow window = EVEREST.windowAt(8848);
        link.moveTo(window);
        final BlockPos clientPos = SUMMIT.atY(8848 - window.offset());

        assertEquals(SUMMIT, assertInstanceOf(ServerboundPlayerActionPacket.class, link.toServer(new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, clientPos, Direction.UP))).getPos());

        final BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(clientPos), Direction.UP, clientPos, false);
        final BlockHitResult received = assertInstanceOf(ServerboundUseItemOnPacket.class, link.toServer(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, 1))).hitResult();
        assertEquals(SUMMIT, received.getBlockPos());
        assertEquals(Vec3.atCenterOf(SUMMIT), received.getLocation());

        assertEquals(8848.5, assertInstanceOf(ServerboundMovePlayerPacket.class, link.toServer(new ServerboundMovePlayerPacket.Pos(0.0, 8848.5 - window.offset(), 0.0, true, false))).getY(0.0));
        assertEquals(8848.5, assertInstanceOf(ServerboundMovePlayerPacket.class, link.toServer(new ServerboundMovePlayerPacket.PosRot(0.0, 8848.5 - window.offset(), 0.0, 0.0f, 0.0f, true, false))).getY(0.0));
    }

    @Test
    void bothDirectionsSwitchAtTheRightMoment() {
        final Link link = new Link();
        final HeightWindow low = EVEREST.windowAt(1700);
        final HeightWindow high = EVEREST.follow(low, 1800);
        assertEquals(768, high.offset() - low.offset());
        link.moveTo(low);

        // The server has decided to move, but the announcement is still waiting to be written
        final ClientboundPlayerPositionPacket announcement = link.heights.announce(high, low.offset() - high.offset());
        assertEquals(high, link.heights.current());
        assertEquals(1800 - low.offset(), assertInstanceOf(ClientboundBlockUpdatePacket.class, link.toClient(new ClientboundBlockUpdatePacket(SUMMIT.atY(1800), STONE))).getPos().getY());

        final ClientboundPlayerPositionPacket announced = assertInstanceOf(ClientboundPlayerPositionPacket.class, link.toClient(announcement));
        assertEquals(-768.0, announced.change().position().y, "the client moves the player down by as much as the world");
        assertEquals(1800 - high.offset(), assertInstanceOf(ClientboundBlockUpdatePacket.class, link.toClient(new ClientboundBlockUpdatePacket(SUMMIT.atY(1800), STONE))).getPos().getY());

        // These were sent before the client heard of the move
        assertEquals(1800.0, assertInstanceOf(ServerboundMovePlayerPacket.class, link.toServer(new ServerboundMovePlayerPacket.Pos(0.0, 1800.0 - low.offset(), 0.0, true, false))).getY(0.0));

        // The confirmation has the new position of the client already
        final double clientY = 1800.0 - low.offset() + announced.change().position().y;
        assertEquals(1800.0, assertInstanceOf(ServerboundAcceptTeleportationPacket.class, link.toServer(new ServerboundAcceptTeleportationPacket(announced.id(), 0.0, clientY, 0.0, 0.0f, 0.0f))).y());
        assertEquals(1800.0, assertInstanceOf(ServerboundMovePlayerPacket.class, link.toServer(new ServerboundMovePlayerPacket.Pos(0.0, clientY, 0.0, true, false))).getY(0.0));
    }

    @Test
    void severalMovesCanBeOnTheirWay() {
        final Link link = new Link();
        final List<HeightWindow> windows = Stream.of(64, 3000, 6000, 8848).map(EVEREST::windowAt).toList();
        final int[] ids = windows.stream().mapToInt(window -> assertInstanceOf(ClientboundPlayerPositionPacket.class, link.toClient(link.heights.announce(window, 0.0))).id()).toArray();
        for (int index = 0; index < ids.length; index++) {
            link.toServer(new ServerboundAcceptTeleportationPacket(ids[index], 0.0, 0.0, 0.0, 0.0f, 0.0f));
            assertEquals(windows.get(index).offset(), assertInstanceOf(ServerboundMovePlayerPacket.class, link.toServer(new ServerboundMovePlayerPacket.Pos(0.0, 0.0, 0.0, true, false))).getY(-1.0));
        }
    }

    @Test
    void leavingATallWorldRemovesTheWindow() {
        final Link link = new Link();
        link.moveTo(EVEREST.windowAt(8848));
        link.moveTo(null);
        final BlockPos pos = SUMMIT.atY(100);
        assertEquals(pos, assertInstanceOf(ClientboundBlockUpdatePacket.class, link.toClient(new ClientboundBlockUpdatePacket(pos, STONE))).getPos());
        assertEquals(100.0, assertInstanceOf(ServerboundMovePlayerPacket.class, link.toServer(new ServerboundMovePlayerPacket.Pos(0.0, 100.0, 0.0, true, false))).getY(0.0));
    }

    @Test
    void ordinaryTeleportsDoNotChangeTheWindow() {
        final Link link = new Link();
        final HeightWindow window = EVEREST.windowAt(8848);
        link.moveTo(window);
        // The server's own teleports have positive ids, and a client may confirm anything
        link.toServer(new ServerboundAcceptTeleportationPacket(5, 0.0, 0.0, 0.0, 0.0f, 0.0f));
        link.toServer(new ServerboundAcceptTeleportationPacket(-999, 0.0, 0.0, 0.0, 0.0f, 0.0f));
        assertEquals(window.offset(), assertInstanceOf(ServerboundMovePlayerPacket.class, link.toServer(new ServerboundMovePlayerPacket.Pos(0.0, 0.0, 0.0, true, false))).getY(-1.0));
        assertEquals(0, BuiltInRegistries.BLOCK.getId(Blocks.AIR));
    }
}
