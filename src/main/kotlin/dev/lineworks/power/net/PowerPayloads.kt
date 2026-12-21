package dev.lineworks.power.net

import net.minecraft.core.BlockPos
import net.minecraft.core.UUIDUtil
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.ChunkPos
import net.neoforged.neoforge.network.PacketDistributor
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent
import net.neoforged.neoforge.network.handling.IPayloadContext
import dev.lineworks.id
import dev.lineworks.power.Voltage
import dev.lineworks.power.network.PowerSavedData
import dev.lineworks.power.network.PowerSpan
import dev.lineworks.power.network.SpanView
import java.util.UUID

data class SpanPayload(val revision: Int, val add: Boolean, val span: SpanView) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<SpanPayload>(id("span"))
        val STREAM: StreamCodec<RegistryFriendlyByteBuf, SpanPayload> = StreamCodec.of(::encode, ::decode)
        private fun encode(buf: RegistryFriendlyByteBuf, payload: SpanPayload) {
            buf.writeVarInt(payload.revision)
            buf.writeBoolean(payload.add)
            writeView(buf, payload.span)
        }
        private fun decode(buf: RegistryFriendlyByteBuf) = SpanPayload(buf.readVarInt(), buf.readBoolean(), readView(buf))
    }
}

data class SnapshotPayload(val revision: Int, val replace: Boolean, val spans: List<SpanView>) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<SnapshotPayload>(id("span_snapshot"))
        val STREAM: StreamCodec<RegistryFriendlyByteBuf, SnapshotPayload> = StreamCodec.of(::encode, ::decode)
        private fun encode(buf: RegistryFriendlyByteBuf, payload: SnapshotPayload) {
            buf.writeVarInt(payload.revision)
            buf.writeBoolean(payload.replace)
            buf.writeVarInt(payload.spans.size)
            payload.spans.forEach { writeView(buf, it) }
        }
        private fun decode(buf: RegistryFriendlyByteBuf): SnapshotPayload {
            val revision = buf.readVarInt()
            val replace = buf.readBoolean()
            val size = buf.readVarInt()
            return SnapshotPayload(revision, replace, List(size) { readView(buf) })
        }
    }
}

data class SelectPayload(val active: Boolean, val x: Int, val y: Int, val z: Int, val voltage: String, val meters: Int, val port: Int = 0) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<SelectPayload>(id("select"))
        val STREAM = object : StreamCodec<RegistryFriendlyByteBuf, SelectPayload> {
            override fun encode(buf: RegistryFriendlyByteBuf, value: SelectPayload) {
                buf.writeBoolean(value.active)
                buf.writeBlockPos(BlockPos(value.x, value.y, value.z))
                buf.writeUtf(value.voltage)
                buf.writeVarInt(value.meters)
                buf.writeVarInt(value.port)
            }

            override fun decode(buf: RegistryFriendlyByteBuf): SelectPayload {
                val active = buf.readBoolean()
                val pos = buf.readBlockPos()
                return SelectPayload(active, pos.x, pos.y, pos.z, buf.readUtf(), buf.readVarInt(), buf.readVarInt())
            }
        }
    }
}


data class LineActivity(val span: UUID) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<LineActivity>(id("line_activity"))
        val STREAM: StreamCodec<RegistryFriendlyByteBuf, LineActivity> =
            StreamCodec.composite(UUIDUtil.STREAM_CODEC, LineActivity::span, ::LineActivity)
    }
}

data class SnapshotRequestPayload(val revision: Int) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<SnapshotRequestPayload>(id("span_request"))
        val STREAM: StreamCodec<RegistryFriendlyByteBuf, SnapshotRequestPayload> = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, SnapshotRequestPayload::revision, ::SnapshotRequestPayload
        )
    }
}

object PowerPackets {
    fun register(event: RegisterPayloadHandlersEvent) {
        val registrar = event.registrar("5")
        Meter.register(event)
        registrar.playToServer(InspectRequest.TYPE, InspectRequest.STREAM) { packet, context ->
            context.enqueueWork { GridDebug.inspect(context.player() as ServerPlayer, packet.pos) }
        }
        registrar.playToClient(GridInfo.TYPE, GridInfo.STREAM) { packet, context ->
            context.enqueueWork { ClientHooks.info(packet) }
        }
        registrar.playToClient(GridPulse.TYPE, GridPulse.STREAM) { packet, context ->
            context.enqueueWork { ClientHooks.pulse(packet) }
        }
        registrar.playToClient(LineActivity.TYPE, LineActivity.STREAM) { packet, context ->
            context.enqueueWork { ClientHooks.activity(packet.span) }
        }
        registrar.playToClient(SpanPayload.TYPE, SpanPayload.STREAM, ::handleSpan)
        registrar.playToClient(SnapshotPayload.TYPE, SnapshotPayload.STREAM, ::handleSnapshot)
        registrar.playToClient(SelectPayload.TYPE, SelectPayload.STREAM, ::handleSelect)
        registrar.playToServer(SnapshotRequestPayload.TYPE, SnapshotRequestPayload.STREAM, ::handleRequest)
    }

    private fun handleSpan(payload: SpanPayload, context: IPayloadContext) {
        context.enqueueWork { ClientHooks.span(payload) }
    }
    private fun handleSnapshot(payload: SnapshotPayload, context: IPayloadContext) {
        context.enqueueWork { ClientHooks.snapshot(payload) }
    }
    private fun handleSelect(payload: SelectPayload, context: IPayloadContext) {
        context.enqueueWork { ClientHooks.select(payload) }
    }
    private fun handleRequest(payload: SnapshotRequestPayload, context: IPayloadContext) {
        context.enqueueWork {
            val player = context.player() as? ServerPlayer ?: return@enqueueWork
            SpanSync.sendVisible(player)
        }
    }
}

/** Клиентские обработчики подставляются только на клиенте. */
object ClientHooks {
    var info: (GridInfo) -> Unit = {}
    var pulse: (GridPulse) -> Unit = {}
    var activity: (UUID) -> Unit = {}
    var transformer: (dev.lineworks.power.block.PowerNodeBlockEntity) -> Unit = {}
    var span: (SpanPayload) -> Unit = {}
    var snapshot: (SnapshotPayload) -> Unit = {}
    var select: (SelectPayload) -> Unit = {}
}

object SpanSync {
    /** Учитываем игроков у середины длинного пролёта, даже если обе опоры за пределами слышимости. */
    fun activity(level: ServerLevel, data: PowerSavedData, span: PowerSpan) {
        val a = data.nodes[span.a]?.pos ?: return
        val b = data.nodes[span.b]?.pos ?: return
        val (min, max) = dev.lineworks.power.PowerCurve.bounds(a, b)
        for (player in level.players()) {
            val pos = player.blockPosition()
            if (pos.x in min.x - 10..max.x + 10 && pos.y in min.y - 10..max.y + 10 &&
                pos.z in min.z - 10..max.z + 10) {
                PacketDistributor.sendToPlayer(player, LineActivity(span.id))
            }
        }
    }

    fun broadcastAdd(level: ServerLevel, span: PowerSpan) {
        val data = PowerSavedData.get(level)
        val view = data.view(span) ?: return
        sendIntersecting(level, span, SpanPayload(data.revision, true, view))
    }

    fun broadcastRemove(level: ServerLevel, span: PowerSpan) {
        val data = PowerSavedData.get(level)
        val view = data.view(span) ?: return
        broadcastRemove(level, view)
    }

    fun broadcastRemove(level: ServerLevel, view: SpanView) {
        val data = PowerSavedData.get(level)
        sendIntersecting(level, view, SpanPayload(data.revision, false, view))
    }

    fun broadcastNode(level: ServerLevel, pos: net.minecraft.core.BlockPos) {
        val data = PowerSavedData.get(level)
        val node = data.nodeAt(pos) ?: return
        data.spansOf(node.id).forEach { span ->
            val view = data.view(span) ?: return@forEach
            sendIntersecting(level, span, SpanPayload(data.revision, true, view))
        }
    }

    fun sendChunk(player: ServerPlayer, chunk: ChunkPos) {
        val level = player.serverLevel()
        val data = PowerSavedData.get(level)
        val views = data.spansIntersecting(chunk).mapNotNull(data::view)
        PacketDistributor.sendToPlayer(player, SnapshotPayload(data.revision, false, views))
    }

    fun sendVisible(player: ServerPlayer) {
        val level = player.serverLevel()
        val data = PowerSavedData.get(level)
        val views = data.spans.values.mapNotNull(data::view)
        PacketDistributor.sendToPlayer(player, SnapshotPayload(data.revision, true, views))
    }

    private fun sendIntersecting(level: ServerLevel, span: PowerSpan, payload: SpanPayload) {
        val data = PowerSavedData.get(level)
        val view = data.view(span) ?: return
        sendIntersecting(level, view, payload)
    }

    private fun sendIntersecting(level: ServerLevel, view: SpanView, payload: SpanPayload) {
        val a = net.minecraft.core.BlockPos(view.ax, view.ay, view.az)
        val b = net.minecraft.core.BlockPos(view.bx, view.by, view.bz)
        val (min, max) = dev.lineworks.power.PowerCurve.bounds(a, b)
        val sent = HashSet<ServerPlayer>()
        for (cx in (min.x shr 4)..(max.x shr 4)) {
            for (cz in (min.z shr 4)..(max.z shr 4)) {
                level.chunkSource.chunkMap.getPlayers(ChunkPos(cx, cz), false).forEach { player ->
                    if (sent.add(player)) PacketDistributor.sendToPlayer(player, payload)
                }
            }
        }
    }
}

private fun writeView(buf: RegistryFriendlyByteBuf, span: SpanView) {
    UUIDUtil.STREAM_CODEC.encode(buf, span.id)
    buf.writeInt(span.ax); buf.writeInt(span.ay); buf.writeInt(span.az)
    buf.writeInt(span.bx); buf.writeInt(span.by); buf.writeInt(span.bz)
    buf.writeUtf(span.voltage.serializedName)
    buf.writeBoolean(span.open)
    buf.writeVarInt(span.aPort)
    buf.writeVarInt(span.bPort)
}

private fun readView(buf: RegistryFriendlyByteBuf): SpanView {
    val id: UUID = UUIDUtil.STREAM_CODEC.decode(buf)
    return SpanView(
        id, buf.readInt(), buf.readInt(), buf.readInt(),
        buf.readInt(), buf.readInt(), buf.readInt(),
        Voltage.byId(buf.readUtf()), buf.readBoolean(), buf.readVarInt(), buf.readVarInt()
    )
}
