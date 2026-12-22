import io.netty.bootstrap.Bootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.handler.codec.ByteToMessageCodec;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.LayeredRegistryAccess;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.RegistrySynchronization;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.CompressionDecoder;
import net.minecraft.network.CompressionEncoder;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.Varint21FrameDecoder;
import net.minecraft.network.Varint21LengthFieldPrepender;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.common.ClientboundUpdateTagsPacket;
import net.minecraft.network.protocol.common.ServerboundClientInformationPacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.configuration.ClientboundFinishConfigurationPacket;
import net.minecraft.network.protocol.configuration.ClientboundRegistryDataPacket;
import net.minecraft.network.protocol.configuration.ClientboundSelectKnownPacks;
import net.minecraft.network.protocol.configuration.ConfigurationProtocols;
import net.minecraft.network.protocol.configuration.ServerboundFinishConfigurationPacket;
import net.minecraft.network.protocol.configuration.ServerboundSelectKnownPacks;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.CommonPlayerSpawnInfo;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.network.protocol.handshake.ClientIntent;
import net.minecraft.network.protocol.handshake.ClientIntentionPacket;
import net.minecraft.network.protocol.handshake.HandshakeProtocols;
import net.minecraft.network.protocol.login.ClientboundLoginCompressionPacket;
import net.minecraft.network.protocol.login.ClientboundLoginDisconnectPacket;
import net.minecraft.network.protocol.login.ClientboundLoginFinishedPacket;
import net.minecraft.network.protocol.login.LoginProtocols;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.network.protocol.login.ServerboundLoginAcknowledgedPacket;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.RegistryLayer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.tags.TagLoader;
import net.minecraft.tags.TagNetworkSerialization;
import net.minecraft.util.Util;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.entity.player.ChatVisiblity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.Vec3;

/**
 * Simulated players that join a server at the same time, climb next to the mountain of the test plugin and check every
 * chunk they receive.
 *
 * <p>They run in their own process and use the packets of the server jar, but without any window, so they see exactly the
 * bytes a vanilla client sees. Run by {@code run_bot_test.py} as a single source file with the server on the classpath.</p>
 */
public final class Bots {

    static final double START = 1500.0;
    static final double END = 9600.0;
    static final double SPEED = 5.0;
    static final int VIEW_DISTANCE = 8;
    static final String TALL_WORLD = "minecraft:everest";

    // The server jar sends System.out to its log
    static final PrintStream OUT = System.out;

    static RegistryAccess registries;

    public static void main(final String[] args) throws Exception {
        final int port = Integer.parseInt(args[0]);
        final int count = Integer.parseInt(args[1]);
        SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();

        final MultiThreadIoEventLoopGroup group = new MultiThreadIoEventLoopGroup(3, NioIoHandler.newFactory());
        final CountDownLatch done = new CountDownLatch(count);
        final List<Bot> bots = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            final Bot bot = new Bot("Bot" + index, port, done);
            bots.add(bot);
            new Bootstrap().group(group).channel(NioSocketChannel.class).handler(new ChannelInitializer<Channel>() {
                @Override
                protected void initChannel(final Channel channel) {
                    channel.pipeline()
                        .addLast("splitter", new Varint21FrameDecoder(null))
                        .addLast("prepender", new Varint21LengthFieldPrepender())
                        .addLast("codec", bot.codec)
                        .addLast("bot", bot);
                }
            }).connect("127.0.0.1", port).sync();
            Thread.sleep(150);
        }
        final boolean finished = done.await(400, TimeUnit.SECONDS);
        for (final Bot bot : bots) {
            OUT.println("BOT " + bot);
        }
        OUT.println(finished ? "HOLD" : "TIMEOUT");
        // The script compares with what the server says before it lets the bots go
        System.in.read();
        group.shutdownGracefully().sync();
        System.exit(0);
    }

    /** The shape of the mountain, see MountainGenerator of the test plugin. */
    static int surface(final int x, final int z) {
        final double distance = Math.sqrt((double) x * x + (double) z * z);
        return distance >= 160 ? 64 : 64 + (int) Math.round((8848 - 64) * Math.pow(1.0 - distance / 160, 1.5));
    }

    static final class Codec extends ByteToMessageCodec<Packet<?>> {
        volatile ProtocolInfo<?> in = LoginProtocols.CLIENTBOUND;
        volatile ProtocolInfo<?> out = HandshakeProtocols.SERVERBOUND;
        long bytes;

        @Override
        @SuppressWarnings("unchecked")
        protected void encode(final ChannelHandlerContext ctx, final Packet<?> packet, final ByteBuf buffer) {
            ((StreamCodec<ByteBuf, Packet<?>>) (StreamCodec<?, ?>) this.out.codec()).encode(buffer, packet);
        }

        @Override
        protected void decode(final ChannelHandlerContext ctx, final ByteBuf buffer, final List<Object> output) {
            this.bytes += buffer.readableBytes();
            final Packet<?> packet = (Packet<?>) this.in.codec().decode(buffer);
            if (buffer.isReadable()) {
                throw new IllegalStateException(packet.type() + " has " + buffer.readableBytes() + " bytes left");
            }
            output.add(packet);
        }
    }

    static final class Bot extends SimpleChannelInboundHandler<Packet<?>> {
        final Codec codec = new Codec();
        final String name;
        final int port;
        final CountDownLatch done;
        final Map<ResourceKey<? extends Registry<?>>, List<RegistrySynchronization.PackedRegistryEntry>> elements = new HashMap<>();
        final Map<ResourceKey<? extends Registry<?>>, TagNetworkSerialization.NetworkPayload> tags = new HashMap<>();
        PalettedContainerFactory containers;
        DimensionType dimension;
        boolean tall;
        boolean positioned;
        boolean finished;
        PositionMoveRotation position = new PositionMoveRotation(Vec3.ZERO, Vec3.ZERO, 0.0f, 0.0f);
        double altitude;
        int windowMoves;
        int correctedMoves;
        int chunks;
        int checkedColumns;
        int blockChanges;
        int ticks;
        int known;
        String problem;

        Bot(final String name, final int port, final CountDownLatch done) {
            this.name = name;
            this.port = port;
            this.done = done;
        }

        @Override
        public void channelActive(final ChannelHandlerContext ctx) {
            ctx.writeAndFlush(new ClientIntentionPacket(SharedConstants.getProtocolVersion(), "127.0.0.1", this.port, ClientIntent.LOGIN));
            this.codec.out = LoginProtocols.SERVERBOUND;
            ctx.writeAndFlush(new ServerboundHelloPacket(this.name, UUID.nameUUIDFromBytes(("OfflinePlayer:" + this.name).getBytes())));
        }

        void fail(final String text) {
            if (this.problem == null) {
                this.problem = text;
                OUT.println("FAILED " + this.name + ": " + text);
                this.finish();
            }
        }

        void finish() {
            if (!this.finished) {
                this.finished = true;
                this.done.countDown();
            }
        }

        @Override
        public void exceptionCaught(final ChannelHandlerContext ctx, final Throwable cause) {
            cause.printStackTrace(OUT);
            this.fail(cause.toString());
            ctx.close();
        }

        @Override
        public void channelInactive(final ChannelHandlerContext ctx) {
            if (!this.finished) {
                this.fail("the connection was closed");
            }
        }

        @Override
        protected void channelRead0(final ChannelHandlerContext ctx, final Packet<?> message) {
            switch (message) {
                case final ClientboundLoginDisconnectPacket packet -> this.fail("refused: " + packet.reason().getString());
                case final ClientboundDisconnectPacket packet -> this.fail("kicked: " + packet.reason().getString());
                case final ClientboundLoginCompressionPacket packet -> {
                    ctx.pipeline().addAfter("splitter", "decompress", new CompressionDecoder(packet.getCompressionThreshold(), true));
                    ctx.pipeline().addAfter("prepender", "compress", new CompressionEncoder(packet.getCompressionThreshold()));
                }
                case final ClientboundLoginFinishedPacket _ -> {
                    this.codec.in = ConfigurationProtocols.CLIENTBOUND;
                    ctx.writeAndFlush(ServerboundLoginAcknowledgedPacket.INSTANCE);
                    this.codec.out = ConfigurationProtocols.SERVERBOUND;
                    ctx.writeAndFlush(new ServerboundClientInformationPacket(new ClientInformation("en_us", VIEW_DISTANCE, ChatVisiblity.FULL, true, 0, HumanoidArm.RIGHT, false, true, ParticleStatus.MINIMAL)));
                }
                case final ClientboundSelectKnownPacks _ -> ctx.writeAndFlush(new ServerboundSelectKnownPacks(List.of()));
                case final ClientboundRegistryDataPacket packet -> this.elements.computeIfAbsent(packet.registry(), _ -> new ArrayList<>()).addAll(packet.entries());
                case final ClientboundUpdateTagsPacket packet -> this.tags.putAll(packet.tags());
                case final ClientboundFinishConfigurationPacket _ -> {
                    final RegistryAccess access = loadRegistries(this.elements, this.tags);
                    this.containers = PalettedContainerFactory.create(access);
                    this.codec.in = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access));
                    ctx.writeAndFlush(ServerboundFinishConfigurationPacket.INSTANCE);
                    this.codec.out = GameProtocols.SERVERBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access), new GameProtocols.Context() {
                        @Override
                        public boolean hasInfiniteMaterials() {
                            return true;
                        }

                        @Override
                        public boolean canUseCommandBlocks() {
                            return true;
                        }
                    });
                    ctx.executor().scheduleAtFixedRate(() -> this.tick(ctx), 50, 50, TimeUnit.MILLISECONDS);
                }
                case final ClientboundKeepAlivePacket packet -> ctx.writeAndFlush(new ServerboundKeepAlivePacket(packet.getId()));
                case final ClientboundPingPacket packet -> ctx.writeAndFlush(new ServerboundPongPacket(packet.getId()));
                case final ClientboundLoginPacket packet -> this.enter(packet.commonPlayerSpawnInfo());
                case final ClientboundRespawnPacket packet -> this.enter(packet.commonPlayerSpawnInfo());
                case final ClientboundPlayerPositionPacket packet -> this.teleport(ctx, packet);
                case final ClientboundLevelChunkWithLightPacket packet -> this.chunk(packet);
                case final ClientboundForgetLevelChunkPacket _ -> this.known--;
                case final ClientboundBlockUpdatePacket packet -> this.block(packet.getPos().getY());
                case final ClientboundSectionBlocksUpdatePacket packet -> packet.runUpdates((pos, _) -> this.block(pos.getY()));
                default -> {
                    // Everything else only has to be readable
                }
            }
        }

        void enter(final CommonPlayerSpawnInfo info) {
            this.dimension = info.dimensionType().value();
            this.tall = info.dimension().identifier().toString().equals(TALL_WORLD);
            this.positioned = false;
            this.known = 0;
            // What a vanilla client checks when it reads a dimension type
            if (this.dimension.minY() < -2032 || this.dimension.minY() + this.dimension.height() > 2032 || this.dimension.height() > 4064) {
                this.fail("no vanilla client accepts Y " + this.dimension.minY() + " with height " + this.dimension.height());
            }
        }

        // The same as ClientPacketListener#handleMovePlayer
        void teleport(final ChannelHandlerContext ctx, final ClientboundPlayerPositionPacket packet) {
            final double before = this.position.position().y;
            this.position = PositionMoveRotation.calculateAbsolute(this.position, packet.change(), packet.relatives());
            final Vec3 now = this.position.position();
            if (packet.relatives().contains(Relative.Y)) {
                this.windowMoves += now.y == before ? 0 : 1;
            } else if (this.positioned) {
                // The server puts players back if it is too slow to follow
                this.correctedMoves++;
                this.altitude += now.y - before;
            } else {
                this.altitude = this.tall ? START : now.y;
                this.positioned = true;
                ctx.write(new ServerboundPlayerLoadedPacket());
            }
            ctx.writeAndFlush(new ServerboundAcceptTeleportationPacket(packet.id(), now.x, now.y, now.z, this.position.yRot(), this.position.xRot()));
        }

        void block(final int y) {
            this.blockChanges++;
            if (y < this.dimension.minY() || y >= this.dimension.minY() + this.dimension.height()) {
                this.fail("block change outside of the world at Y " + y);
            }
        }

        void chunk(final ClientboundLevelChunkWithLightPacket packet) {
            this.chunks++;
            this.known++;
            final FriendlyByteBuf buffer = packet.chunkData().getReadBuffer();
            final LevelChunkSection[] sections = new LevelChunkSection[this.dimension.height() >> 4];
            for (int index = 0; index < sections.length; index++) {
                sections[index] = new LevelChunkSection(this.containers.createForBlockStates(), this.containers.createForBiomes());
                sections[index].read(buffer);
            }
            if (buffer.isReadable()) {
                this.fail("chunk has " + buffer.readableBytes() + " bytes left");
            }
            final int heightBits = 32 - Integer.numberOfLeadingZeros(this.dimension.height());
            final int heightLongs = (256 + 64 / heightBits - 1) / (64 / heightBits);
            packet.chunkData().getHeightmaps().forEach((type, data) -> {
                if (data.length != heightLongs) {
                    this.fail(type + " has " + data.length + " longs instead of " + heightLongs);
                }
            });
            if (packet.lightData().skyYMask().length() > sections.length + 2 || packet.lightData().skyYMask().cardinality() != packet.lightData().skyUpdates().size()) {
                this.fail("light does not match the world");
            }
            if (this.tall && this.positioned) {
                final double offset = this.altitude - this.position.position().y;
                for (int column = 0; column < 256; column += 17) {
                    this.column(packet.x(), packet.z(), column & 15, column >> 4, sections, offset);
                }
            }
        }

        // Compares a column with the known shape of the mountain
        void column(final int chunkX, final int chunkZ, final int x, final int z, final LevelChunkSection[] sections, final double offset) {
            final int top = surface((chunkX << 4) + x, (chunkZ << 4) + z);
            final int clientTop = (int) Math.round(top - offset);
            if (offset != Math.rint(offset) || clientTop <= -2032 || clientTop >= 2031) {
                return;
            }
            final Block block = blockAt(sections, x, clientTop, z);
            final Block above = blockAt(sections, x, clientTop + 1, z);
            this.checkedColumns++;
            if (block != (top > 5000 ? Blocks.SNOW_BLOCK : Blocks.GRASS_BLOCK) || above != Blocks.AIR) {
                this.fail("wrong terrain in chunk " + chunkX + ", " + chunkZ + " at true Y " + top + ", client Y " + clientTop + ": " + block + " below " + above);
            }
        }

        static Block blockAt(final LevelChunkSection[] sections, final int x, final int y, final int z) {
            return sections[y + 2032 >> 4].getBlockState(x, y & 15, z).getBlock();
        }

        void tick(final ChannelHandlerContext ctx) {
            if (!ctx.channel().isActive() || !this.positioned) {
                return;
            }
            this.ticks++;
            if (this.tall && this.ticks > 200 && this.altitude < END) {
                final Vec3 now = this.position.position().add(0.0, SPEED, 0.0);
                this.position = new PositionMoveRotation(now, Vec3.ZERO, this.position.yRot(), this.position.xRot());
                this.altitude += SPEED;
                ctx.write(new ServerboundMovePlayerPacket.Pos(now, false, false));
            } else if (this.altitude >= END && this.known >= 200) {
                this.finish();
            }
            ctx.writeAndFlush(ServerboundClientTickEndPacket.INSTANCE);
        }

        @Override
        public String toString() {
            return this.name + " altitude=" + this.altitude + " clientY=" + this.position.position().y + " windowMoves=" + this.windowMoves + " correctedMoves=" + this.correctedMoves + " chunks=" + this.chunks
                + " checkedColumns=" + this.checkedColumns + " blockChanges=" + this.blockChanges + " megabytes=" + (this.codec.bytes >> 20) + " problem=" + this.problem;
        }
    }

    // The same as RegistryDataCollector of the client. All bots get the same registries, so once is enough.
    @SuppressWarnings({"unchecked", "rawtypes"})
    static synchronized RegistryAccess loadRegistries(
        final Map<ResourceKey<? extends Registry<?>>, List<RegistrySynchronization.PackedRegistryEntry>> elements,
        final Map<ResourceKey<? extends Registry<?>>, TagNetworkSerialization.NetworkPayload> tags
    ) {
        if (registries != null) {
            return registries;
        }
        final LayeredRegistryAccess<RegistryLayer> base = RegistryLayer.createRegistryAccess();
        final RegistryAccess.Frozen context = base.getAccessForLoading(RegistryLayer.WORLD);
        final Map<ResourceKey<? extends Registry<?>>, RegistryDataLoader.NetworkedRegistryData> data = new HashMap<>();
        elements.forEach((key, entries) -> data.put(key, new RegistryDataLoader.NetworkedRegistryData(entries, TagNetworkSerialization.NetworkPayload.EMPTY)));
        final List<Registry.PendingTags<?>> pending = new ArrayList<>();
        tags.forEach((key, payload) -> {
            if (RegistrySynchronization.isNetworkable(key)) {
                data.compute(key, (_, old) -> new RegistryDataLoader.NetworkedRegistryData(old == null ? List.of() : old.elements(), payload));
            } else {
                final Registry registry = context.lookupOrThrow((ResourceKey) key);
                pending.add(registry.prepareTagReload(payload.resolve(registry)));
            }
        });
        final List<HolderLookup.RegistryLookup<?>> lookups = TagLoader.buildUpdatedLookups(context, pending);
        final RegistryAccess.Frozen received = RegistryDataLoader.load(data, ResourceProvider.EMPTY, lookups, RegistryDataLoader.SYNCHRONIZED_REGISTRIES, Util.backgroundExecutor()).join();
        final RegistryAccess.Frozen result = base.replaceFrom(RegistryLayer.WORLD, received).compositeAccess();
        pending.forEach(Registry.PendingTags::apply);
        BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(result).forEach(components -> components.apply());
        registries = result;
        return result;
    }

    private Bots() {
    }
}
