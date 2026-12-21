package dev.lineworks.power.block

import net.minecraft.core.BlockPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import dev.lineworks.power.NodeKind
import dev.lineworks.power.PowerRegistry

/** The wire endpoint sits above the modules. Never load a neighbouring chunk for validation. */
class IndustrialHousing(private val kind: NodeKind = NodeKind.TRANSFORMER, private val feeder: Boolean = false) {
    private var checked = Long.MIN_VALUE
    private var complete = false
    private val cursor = BlockPos.MutableBlockPos()

    fun ready(level: Level, pos: BlockPos): Boolean {
        val now = level.gameTime
        if (checked != Long.MIN_VALUE && now >= checked && now - checked < 5) return complete
        checked = now
        complete = when (kind) {
            NodeKind.TRANSFORMER -> tank(level, pos)
            NodeKind.STATION_INPUT -> column(level, pos, 0, 0, "winding")
            NodeKind.STATION_OUTPUT -> column(level, pos, 0, 0, "bus")
            NodeKind.TERMINAL -> column(level, pos, 0, 0, "bushing")
            NodeKind.TRAVERSE -> mast(level, pos, 1, 0) || mast(level, pos, 0, 1)
            else -> {
                val centre = when (kind) {
                    NodeKind.BREAKER -> "relay"
                    NodeKind.DISCONNECT -> "drive"
                    NodeKind.JUNCTION -> "bus"
                    else -> error("No switchgear for $kind")
                }
                column(level, pos, 0, 0, centre) &&
                    (feeder || (column(level, pos, 1, 0, "bushing") && column(level, pos, -1, 0, "bushing")) ||
                     (column(level, pos, 0, 1, "bushing") && column(level, pos, 0, -1, "bushing")))
            }
        }
        return complete
    }

    private fun matches(level: Level, pos: BlockPos, x: Int, y: Int, z: Int, block: Block): Boolean {
        cursor.setWithOffset(pos, x, y, z)
        return level.hasChunk(cursor.x shr 4, cursor.z shr 4) && level.getBlockState(cursor).`is`(block)
    }

    private fun column(level: Level, pos: BlockPos, x: Int, z: Int, name: String) =
        matches(level, pos, x, -2, z, Blocks.POLISHED_BLACKSTONE) &&
            matches(level, pos, x, -1, z, PowerRegistry.module(name))

    private fun mast(level: Level, pos: BlockPos, x: Int, z: Int) =
        matches(level, pos, 0, -2, 0, PowerRegistry.module("lattice")) &&
            matches(level, pos, 0, -1, 0, PowerRegistry.module("lattice")) &&
            matches(level, pos, x, -1, z, PowerRegistry.module("bushing")) &&
            matches(level, pos, -x, -1, -z, PowerRegistry.module("bushing"))

    private fun tank(level: Level, pos: BlockPos): Boolean {
        for (dy in -2..-1) for (dx in -1..1) for (dz in -1..1) {
            if (!matches(level, pos, dx, dy, dz, part(dx, dy, dz))) return false
        }
        return true
    }

    companion object {
        fun part(dx: Int, dy: Int, dz: Int): Block = when {
            dy == -2 -> Blocks.POLISHED_BLACKSTONE
            dx == 0 && dz == 0 -> PowerRegistry.module("winding")
            dx != 0 && dz != 0 -> PowerRegistry.module("radiator")
            else -> PowerRegistry.module("bushing")
        }
    }
}
