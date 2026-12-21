package dev.lineworks.power.bench

import net.minecraft.core.BlockPos
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.server.level.ServerPlayer
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent
import dev.lineworks.id
import dev.lineworks.power.Voltage
import dev.lineworks.power.network.PowerNetwork

private fun RegistryFriendlyByteBuf.writeSettings(value: BenchSettings) {
    writeEnum(value.voltage)
    writeVarInt(value.rate)
    writeVarInt(value.amps)
    writeEnum(value.pattern)
    writeEnum(value.signal)
}

private fun RegistryFriendlyByteBuf.readSettings() = BenchSettings(
    readEnum(Voltage::class.java), readVarInt(), readVarInt(), readEnum(Pattern::class.java), readEnum(Signal::class.java)
)

data class BenchRequest(val pos: BlockPos, val change: BenchSettings? = null) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<BenchRequest>(id("bench_request"))
        val STREAM: StreamCodec<RegistryFriendlyByteBuf, BenchRequest> = StreamCodec.of({ buf, value ->
            buf.writeBlockPos(value.pos)
            buf.writeBoolean(value.change != null)
            value.change?.let { buf.writeSettings(it) }
        }, { buf -> BenchRequest(buf.readBlockPos(), if (buf.readBoolean()) buf.readSettings() else null) })
    }
}

data class BenchInfo(
    val pos: BlockPos, val settings: BenchSettings, val limit: Int, val actual: Int, val total: Long, val incomplete: Boolean
) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<BenchInfo>(id("bench_info"))
        val STREAM: StreamCodec<RegistryFriendlyByteBuf, BenchInfo> = StreamCodec.of({ buf, value ->
            buf.writeBlockPos(value.pos)
            buf.writeSettings(value.settings)
            buf.writeVarInt(value.limit)
            buf.writeVarInt(value.actual)
            buf.writeLong(value.total)
            buf.writeBoolean(value.incomplete)
        }, { buf -> BenchInfo(buf.readBlockPos(), buf.readSettings(), buf.readVarInt(), buf.readVarInt(), buf.readLong(), buf.readBoolean()) })
    }
}

object BenchPackets {
    var showBreaker: (BreakerSettings) -> Unit = {}
    var open: (BlockPos, Boolean) -> Unit = { _, _ -> }
    var update: (BenchInfo) -> Unit = {}

    fun register(event: RegisterPayloadHandlersEvent) {
        val registrar = event.registrar("1")
        registrar.playBidirectional(BreakerSettings.TYPE, BreakerSettings.STREAM) { packet, context ->
            context.enqueueWork {
                val player = context.player()
                if (player !is ServerPlayer) {
                    showBreaker(packet)
                    return@enqueueWork
                }
                val level = player.serverLevel()
                val pos = packet.pos
                if (player.isSpectator || !player.mayBuild() || !player.canInteractWithBlock(pos, 1.0)
                    || !level.hasChunk(pos.x shr 4, pos.z shr 4) || !level.mayInteract(player, pos)) return@enqueueWork
                val data = PowerNetwork.data(level)
                val breaker = data.nodeAt(pos)?.breaker ?: return@enqueueWork
                if (packet.amps !in 1..breaker.rating) return@enqueueWork
                breaker.setting = packet.amps
                data.setDirty()
            }
        }
        registrar.playToClient(BenchInfo.TYPE, BenchInfo.STREAM) { packet, context ->
            context.enqueueWork { update(packet) }
        }
        registrar.playToServer(BenchRequest.TYPE, BenchRequest.STREAM) { packet, context ->
            context.enqueueWork {
                val player = context.player() as ServerPlayer
                val level = player.serverLevel()
                val pos = packet.pos
                if (!player.canInteractWithBlock(pos, 1.0) || !level.hasChunk(pos.x shr 4, pos.z shr 4)) return@enqueueWork
                val bench = level.getBlockEntity(pos) as? BenchEntity ?: return@enqueueWork
                if (packet.change != null && !player.isSpectator && (player.isCreative || player.hasPermissions(2))
                    && level.mayInteract(player, pos)) bench.configure(packet.change)
                context.reply(bench.snapshot())
            }
        }
    }
}

data class BreakerSettings(val pos: BlockPos, val amps: Int, val rating: Int) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<BreakerSettings>(id("breaker_settings"))
        val STREAM: StreamCodec<RegistryFriendlyByteBuf, BreakerSettings> = StreamCodec.of({ buf, value ->
            buf.writeBlockPos(value.pos)
            buf.writeVarInt(value.amps)
            buf.writeVarInt(value.rating)
        }, { buf -> BreakerSettings(buf.readBlockPos(), buf.readVarInt(), buf.readVarInt()) })
    }
}
