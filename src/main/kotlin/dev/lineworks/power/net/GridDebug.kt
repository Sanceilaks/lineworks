package dev.lineworks.power.net

import net.minecraft.core.BlockPos
import net.minecraft.core.UUIDUtil
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import dev.lineworks.power.NodeKind
import dev.lineworks.power.network.PowerNetwork
import net.neoforged.neoforge.network.PacketDistributor
import dev.lineworks.id
import dev.lineworks.power.block.PowerNodeBlockEntity
import dev.lineworks.power.network.PowerSavedData
import java.util.Locale
import java.util.UUID
import java.util.WeakHashMap

data class InspectRequest(val pos: BlockPos) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<InspectRequest>(id("grid_inspect"))
        val STREAM: StreamCodec<RegistryFriendlyByteBuf, InspectRequest> =
            StreamCodec.composite(BlockPos.STREAM_CODEC, InspectRequest::pos, ::InspectRequest)
    }
}

data class GridInfo(val pos: BlockPos, val text: String) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<GridInfo>(id("grid_info"))
        val STREAM: StreamCodec<RegistryFriendlyByteBuf, GridInfo> = StreamCodec.composite(
            BlockPos.STREAM_CODEC, GridInfo::pos, ByteBufCodecs.STRING_UTF8, GridInfo::text, ::GridInfo
        )
    }
}

data class GridPulse(val direct: Boolean, val spans: List<UUID>) : CustomPacketPayload {
    override fun type() = TYPE
    companion object {
        val TYPE = CustomPacketPayload.Type<GridPulse>(id("grid_pulse"))
        val STREAM: StreamCodec<RegistryFriendlyByteBuf, GridPulse> = StreamCodec.composite(
            ByteBufCodecs.BOOL, GridPulse::direct, UUIDUtil.STREAM_CODEC.apply(ByteBufCodecs.list(512)),
            GridPulse::spans, ::GridPulse
        )
    }
}

object GridDebug {
    private val observers = WeakHashMap<ServerPlayer, Boolean>()
    private val requests = WeakHashMap<ServerPlayer, Int>()

    fun toggle(player: ServerPlayer): Boolean {
        if (observers.remove(player) != null) {
            PacketDistributor.sendToPlayer(player, GridPulse(false, emptyList()))
            return false
        }
        observers[player] = true
        return true
    }

    // События собираются в уже идущем обходе GridPlan. В спокойном мире работы нет.
    fun trace(level: ServerLevel): Trace? {
        if (observers.isEmpty()) return null
        val viewers = level.players().filter { it in observers }
        return if (viewers.isEmpty()) null else Trace(viewers)
    }

    class Trace(private val viewers: List<ServerPlayer>) {
        val direct = mutableSetOf<UUID>()
        val affected = mutableSetOf<UUID>()

        fun send(data: PowerSavedData) {
            affected.removeAll(direct)
            for (player in viewers) {
                val center = player.chunkPosition()
                fun nearby(id: UUID): Boolean {
                    val span = data.spans[id] ?: return false
                    val a = data.nodes[span.a]?.pos ?: return false
                    val b = data.nodes[span.b]?.pos ?: return false
                    return center.x in (minOf(a.x, b.x) shr 4) - 6..(maxOf(a.x, b.x) shr 4) + 6 &&
                        center.z in (minOf(a.z, b.z) shr 4) - 6..(maxOf(a.z, b.z) shr 4) + 6
                }
                fun flash(ids: Set<UUID>, direct: Boolean) {
                    ids.asSequence().filter(::nearby).chunked(512).forEach {
                        PacketDistributor.sendToPlayer(player, GridPulse(direct, it))
                    }
                }
                flash(direct, true)
                flash(affected, false)
            }
        }
    }

    fun inspect(player: ServerPlayer, pos: BlockPos) {
        if (player.tickCount - (requests[player] ?: -4) < 4 || !pos.closerToCenterThan(player.eyePosition, 16.0)) return
        requests[player] = player.tickCount
        val level = player.serverLevel()
        if (!level.hasChunk(pos.x shr 4, pos.z shr 4)) return
        val data = PowerSavedData.get(level)
        val node = data.nodeAt(pos) ?: return
        val be = level.getBlockEntity(pos) as? PowerNodeBlockEntity ?: return
        val now = level.gameTime
        fun age(tick: Long) = if (tick == Long.MIN_VALUE) "-" else "${now - tick}t"
        val lines = buildList {
            add("${node.kind} #${node.id.toString().take(8)}  rev=${data.revision}  t=$now")
            val config = when (node.kind) {
                NodeKind.TERMINAL -> "mode=${node.mode}"
                NodeKind.TRANSFORMER -> if (node.stepUp) "step=UP" else "step=DOWN"
                NodeKind.DISCONNECT, NodeKind.BREAKER -> "closed=${node.closed} trip=${node.tripped}"
                else -> "facing=${node.facing}"
            }
            add("$config status=${PowerNetwork.status(level, node)}")
            node.breaker?.let { add("setting=${it.setting}A heat=${(it.heatAt(now) * 100).toInt()}%") }
            if (be.isFeeder()) add("backup delay=${node.breaker?.delayTicks}/8t")
            if (node.kind.station) {
                val info = StationInfo.read(be, data)
                if (info == null) add("INCOMPLETE: check bases, modules and facing")
                else addAll(info.lines(now))
            } else add("FE=${be.energy}/${be.energyHigh}  flow=${node.lastFlow} @${age(node.lastTick)}  conflict=${be.conflict}")
            for (tier in node.ports.map { it.voltage }.distinct()) {
                val branch = data.grid?.branch(node.id, tier)
                if (branch == null) {
                    add("$tier  disconnected")
                    continue
                }
                val state = when {
                    branch.circuit.pending -> "pending"
                    branch.skipped -> "deferred"
                    branch.sleeping -> "sleep"
                    branch.energized -> "active"
                    else -> "idle"
                }
                add("$tier #${branch.ledger.id.toString().take(8)} $state  nodes=${branch.nodes.size} spans=${branch.spans.size}")
                add("rebuilt=${age(branch.builtAt)} cost=${branch.buildNanos / 1000}us")
                add("apply=${branch.updates} ${branch.updatesIn20Ticks(now)}/20t last=${age(branch.lastProcessed)} dt=${branch.lastNanos / 1000}us")
                add("solves=${branch.circuit.solves} cache=${branch.circuit.cacheHits} iter=${branch.circuit.iterations} lastFE=${branch.lastDelivered}")
            }
            for (span in data.spansOf(node.id)) {
                val a = span.a == node.id
                val port = if (a) span.aPort else span.bPort
                val volts = if (a) span.voltsA else span.voltsB
                add(String.format(Locale.ROOT, "p%d %s %dm %.1fV %.2fA %.2fW loss %.1f°C",
                    port, span.voltage, span.meters, volts, span.amps, span.wattsLost, span.temperature))
            }
        }
        PacketDistributor.sendToPlayer(player, GridInfo(pos, lines.joinToString("\n")))
    }
}
