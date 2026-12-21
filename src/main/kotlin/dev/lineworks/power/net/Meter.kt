package dev.lineworks.power.net

import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.server.level.ServerPlayer
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent
import dev.lineworks.id
import dev.lineworks.power.*
import dev.lineworks.power.bench.BenchEntity
import dev.lineworks.power.block.PowerNodeBlockEntity
import dev.lineworks.power.network.PowerNetwork
import java.util.WeakHashMap
import net.neoforged.neoforge.network.PacketDistributor
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.world.level.block.Block

data class MeterRequest(val pos: BlockPos) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<MeterRequest>(id("meter_request"))
        val STREAM: StreamCodec<RegistryFriendlyByteBuf, MeterRequest> =
            StreamCodec.composite(BlockPos.STREAM_CODEC, MeterRequest::pos, ::MeterRequest)
    }
}

data class MeterReading(val pos: BlockPos, val data: CompoundTag) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<MeterReading>(id("meter_reading"))
        val STREAM: StreamCodec<RegistryFriendlyByteBuf, MeterReading> = StreamCodec.of({ buf, value ->
            buf.writeBlockPos(value.pos)
            buf.writeNbt(value.data)
        }, { buf -> MeterReading(buf.readBlockPos(), buf.readNbt() ?: CompoundTag()) })
    }
}

data class MeterFollow(val pos: BlockPos, val enabled: Boolean) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<MeterFollow>(id("meter_follow"))
        val STREAM: StreamCodec<RegistryFriendlyByteBuf, MeterFollow> = StreamCodec.composite(
            BlockPos.STREAM_CODEC, MeterFollow::pos, ByteBufCodecs.BOOL, MeterFollow::enabled, ::MeterFollow
        )
    }
}

object Meter {
    val MAX_TRACKED get() = PowerConfig.maxTracked
    private val targets = WeakHashMap<ServerPlayer, MutableMap<BlockPos, Block>>()

    fun clear(player: ServerPlayer) {
        targets.remove(player)
        last.remove(player)
    }

    // Only the client keeps a time series. Never load a chunk to sample a meter.
    fun sample(player: ServerPlayer) {
        val entries = targets[player] ?: return
        val level = player.serverLevel()
        entries.entries.removeIf { (pos, expected) ->
            if (!level.hasChunk(pos.x shr 4, pos.z shr 4)) return@removeIf false
            val data = if (level.getBlockState(pos).block === expected) snapshot(player, pos, true) else null
            PacketDistributor.sendToPlayer(player, MeterReading(pos, CompoundTag().apply {
                putBoolean("sample", true)
                putBoolean("active", data != null)
                putDouble("flow", data?.getDouble("flow") ?: 0.0)
                putLong("time", level.gameTime)
            }))
            data == null
        }
    }

    var open: (BlockPos) -> Unit = {}
    var update: (MeterReading) -> Unit = {}
    private val last = WeakHashMap<ServerPlayer, Int>()

    fun register(event: RegisterPayloadHandlersEvent) {
        val registrar = event.registrar("1")
        registrar.playToServer(MeterFollow.TYPE, MeterFollow.STREAM) { packet, context ->
            context.enqueueWork {
                val player = context.player() as ServerPlayer
                val level = player.serverLevel()
                val pos = packet.pos
                val watched = targets.getOrPut(player) { mutableMapOf() }
                if (!packet.enabled) watched.remove(pos)
                else if (watched.size < MAX_TRACKED && player.canInteractWithBlock(pos, 1.0) &&
                    level.hasChunk(pos.x shr 4, pos.z shr 4)) {
                    val be = level.getBlockEntity(pos)
                    if (be is PowerNodeBlockEntity || be is BenchEntity) watched[pos] = be.blockState.block
                }
                context.reply(MeterReading(pos, CompoundTag().apply {
                    putBoolean("active", pos in watched)
                }))
            }
        }
        registrar.playToClient(MeterReading.TYPE, MeterReading.STREAM) { packet, context ->
            context.enqueueWork { update(packet) }
        }
        registrar.playToServer(MeterRequest.TYPE, MeterRequest.STREAM) { packet, context ->
            context.enqueueWork {
                val player = context.player() as ServerPlayer
                val pos = packet.pos
                if (player.tickCount - (last[player] ?: -3) < 3) return@enqueueWork
                last[player] = player.tickCount
                val level = player.serverLevel()
                if (!player.canInteractWithBlock(pos, 1.0) || !level.hasChunk(pos.x shr 4, pos.z shr 4)) return@enqueueWork
                val tag = snapshot(player, pos) ?: return@enqueueWork
                context.reply(MeterReading(pos, tag))
            }
        }
    }

    private fun snapshot(player: ServerPlayer, pos: BlockPos, sample: Boolean = false): CompoundTag? {
        val level = player.serverLevel()
        val tag = CompoundTag()
        val be = level.getBlockEntity(pos)
        val watts = PowerConfig.wattsPerTickFE()
        tag.putDouble("factor", watts)
        if (be is BenchEntity) {
            val info = be.snapshot()
            tag.putString("tier", be.voltage.name)
            tag.putInt("rate", info.settings.rate)
            tag.putInt("limit", info.limit)
            tag.putInt("setting", info.settings.amps)
            tag.putLong("total", info.total)
            tag.putDouble("flow", info.actual.toDouble())
            tag.putString("status", if (info.incomplete) StopReason.INCOMPLETE.key else "")
            tag.putString("pattern", info.settings.pattern.name.lowercase())
            return tag
        }
        if (be !is PowerNodeBlockEntity) return null
        val data = PowerNetwork.data(level)
        val node = data.nodeAt(pos) ?: return null
        if (sample) {
            val value = when {
                node.kind == NodeKind.STATION_INPUT -> be.station.actual.toDouble()
                node.kind == NodeKind.STATION_OUTPUT -> be.stationPeer()?.station?.draw?.toDouble() ?: 0.0
                else -> data.spansOf(node.id).maxOfOrNull {
                    it.amps * (if (it.a == node.id) it.voltsA else it.voltsB) / watts
                } ?: 0.0
            }
            tag.putDouble("flow", value)
            return tag
        }
        val now = level.gameTime
        tag.putString("status", PowerNetwork.status(level, node).key)
        tag.putString("tier", be.voltage().name)
        tag.putString("mode", "power.mode.${node.mode.serializedName}")
        tag.putBoolean("up", node.stepUp)
        tag.putBoolean("closed", node.closed)
        tag.putBoolean("trip", node.tripped)
        tag.putInt("buffer", be.energy)
        tag.putInt("capacity", be.voltage().bufferSize())
        tag.putInt("high", be.energyHigh)
        tag.putInt("ports", node.ports.size)
        node.breaker?.let {
            tag.putInt("setting", it.setting)
            tag.putInt("rating", it.rating)
            tag.putInt("heat", (100 * it.heatAt(now)).toInt())
            tag.putInt("delay", if (it.lastTick >= now - 1) it.delayTicks else 0)
        }
        val spans = data.spansOf(node.id).sortedBy { if (it.a == node.id) it.aPort else it.bPort }
        tag.putInt("count", spans.size)
        tag.putDouble("loss", spans.sumOf { it.wattsLost } / watts)
        var peak = 0.0
        spans.forEachIndexed { index, span ->
            val start = span.a == node.id
            val v = if (start) span.voltsA else span.voltsB
            val port = if (start) span.aPort else span.bPort
            val flow = span.amps * v / watts
            peak = maxOf(peak, flow)
            tag.put("line$index", CompoundTag().apply {
                putInt("port", port + 1)
                putString("tier", span.voltage.name)
                putInt("meters", span.meters)
                putDouble("volts", v)
                putDouble("amps", span.amps)
                putDouble("rated", span.voltage.ratedAmps)
                putDouble("temp", span.temperature)
                putDouble("flow", flow)
                putDouble("loss", span.wattsLost / watts)
            })
        }
        tag.putDouble("flow", peak)
        for (tier in node.ports.map { it.voltage }.distinct()) {
            val branch = data.grid?.branch(node.id, tier) ?: continue
            if (branch.lastProcessed == now || branch.lastProcessed == now - 1) {
                tag.putDouble("spent$tier", branch.lastSpent.toDouble())
                tag.putDouble("loss$tier", branch.lastLoss)
            }
        }
        data.grid?.branch(node.id, be.voltage())?.let {
            tag.putString("net", it.ledger.id.toString().take(8))
            tag.putInt("solves", it.solveTicks(now))
            tag.putInt("nodes", it.nodes.size)
        }
        if (node.kind.station) StationInfo.read(be, data)?.let {
            tag.putBoolean("paired", true)
            tag.putInt("buffer", it.input.energy)
            tag.putInt("capacity", it.control.capacity)
            tag.putInt("order", it.control.request)
            tag.putInt("in", it.control.actual)
            tag.putInt("out", it.control.draw)
            tag.putInt("orders", it.control.updates)
            tag.putString("from", it.input.voltage().name)
            tag.putString("to", it.output.voltage().name)
            tag.putInt("upstream", it.upstream?.solveTicks(now) ?: 0)
            tag.putInt("local", it.local?.solveTicks(now) ?: 0)
            tag.putDouble("flow", if (node.kind == NodeKind.STATION_INPUT) it.control.actual.toDouble() else it.control.draw.toDouble())
        }
        return tag
    }
}
