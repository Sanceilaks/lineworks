package dev.lineworks.power.net

import dev.lineworks.power.NodeKind
import dev.lineworks.power.block.PowerNodeBlockEntity
import dev.lineworks.power.network.PowerSavedData
import java.util.UUID

/** Resolve the same two independent circuits when inspecting either cabinet. */
internal class StationInfo private constructor(
    val input: PowerNodeBlockEntity,
    val output: PowerNodeBlockEntity,
    data: PowerSavedData
) {
    val upstream = data.grid?.branch(input.nodeId, input.voltage())
    val local = data.grid?.branch(output.nodeId, output.voltage())
    val control = input.station

    fun lines(now: Long): List<String> = buildList {
        fun short(id: UUID?) = id?.toString()?.take(8) ?: "-"
        add("IN ${input.voltage()} #${short(upstream?.ledger?.id)} → OUT ${output.voltage()} #${short(local?.ledger?.id)}")
        add("request=${control.request} in=${control.actual} out=${control.draw} FE/t")
        val percent = input.energy * 100L / control.capacity.coerceAtLeast(1)
        add("buffer=${input.energy}/${control.capacity} FE ($percent%)")
        add("200t orders=${control.updates} solveTicks IN=${upstream?.solveTicks(now) ?: 0} OUT=${local?.solveTicks(now) ?: 0}")
    }

    companion object {
        fun read(be: PowerNodeBlockEntity, data: PowerSavedData): StationInfo? {
            val peer = be.stationPeer() ?: return null
            return if (be.kind() == NodeKind.STATION_INPUT) StationInfo(be, peer, data)
                else StationInfo(peer, be, data)
        }
    }
}
