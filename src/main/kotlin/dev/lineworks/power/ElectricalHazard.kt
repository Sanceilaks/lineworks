package dev.lineworks.power

import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import dev.lineworks.ModItems
import dev.lineworks.power.block.PowerNodeBlock
import dev.lineworks.power.block.PowerNodeBlockEntity
import dev.lineworks.power.network.PowerNetwork
import dev.lineworks.power.network.PowerNode
import dev.lineworks.power.network.PowerSavedData

internal object ElectricalHazard {
    private fun contact(level: ServerLevel, node: PowerNode, port: Int): Vec3 {
        if (!level.hasChunkAt(node.pos)) return PowerCurve.anchor(node.pos)
        val state = level.getBlockState(node.pos)
        val block = state.block as? PowerNodeBlock ?: return PowerCurve.anchor(node.pos)
        return PowerCurve.pinWorld(node.pos, block.kind, block.voltage, port,
            state.getValue(PowerNodeBlock.FACING), state.getValue(PowerNodeBlock.MAST))
    }

    fun check(player: ServerPlayer) {
        if (!player.isAlive || player.isCreative || player.isSpectator) return
        if (ModItems.suit.all { (type, item) -> player.getItemBySlot(type.slot).item == item.get() }) return
        val level = player.serverLevel()
        val data = PowerSavedData.get(level)
        if (data.nodes.isEmpty()) return
        val grid = data.grid
        val box = player.boundingBox
        val chunk = player.chunkPosition()
        var source: Vec3? = null
        var damage = 0f
        fun consider(tier: Voltage, point: Vec3) {
            val radius = if (tier == Voltage.EHV) 3.0 else 2.0
            val strength = if (tier == Voltage.EHV) 8f else 4f
            if (strength > damage && box.distanceToSqr(point) <= radius * radius) {
                source = point
                damage = strength
            }
        }

        // Charged outputs can be hazardous even before the first wire is attached.
        val min = BlockPos.containing(box.minX - 3, box.minY - 3, box.minZ - 3)
        val max = BlockPos.containing(box.maxX + 3, box.maxY + 3, box.maxZ + 3)
        for (pos in BlockPos.betweenClosed(min, max)) {
            val node = data.nodeAt(pos) ?: continue
            if (node.ports.none { it.voltage >= Voltage.HV } || !level.hasChunkAt(pos)) continue
            val be = level.getBlockEntity(pos) as? PowerNodeBlockEntity ?: continue
            if (be.conflict || !be.assembled(level)) continue
            for (tier in node.ports.map { it.voltage }.distinct()) {
                if (tier < Voltage.HV) continue
                if (grid?.branch(node.id, tier)?.energized == true || PowerNetwork.sourceEnergy(data, be, tier) > 0) {
                    consider(tier, Vec3.atCenterOf(pos))
                }
            }
        }

        val seen = hashSetOf<java.util.UUID>()
        for (x in chunk.x - 1..chunk.x + 1) for (z in chunk.z - 1..chunk.z + 1) {
            for (span in data.spansIntersecting(ChunkPos(x, z))) {
                if (span.voltage < Voltage.HV || span.removed || !seen.add(span.id)) continue
                val branch = grid?.branch(span.a, span.voltage) ?: continue
                if (!branch.energized || grid.branch(span.b, span.voltage) !== branch) continue
                val a = contact(level, data.nodes.getValue(span.a), span.aPort)
                val b = contact(level, data.nodes.getValue(span.b), span.bPort)
                consider(span.voltage, nearestPoint(box, a, b))
            }
        }
        val start = source ?: return
        if (!player.hurt(level.damageSources().lightningBolt(), damage)) return
        level.playSound(null, player.blockPosition(), SoundEvents.TRIDENT_THUNDER.value(), SoundSource.BLOCKS, 0.3f, 1.8f)
        for (i in 0..14) {
            val p = start.lerp(box.center, i / 14.0)
            level.sendParticles(ParticleTypes.ELECTRIC_SPARK, p.x, p.y, p.z, 2, 0.05, 0.05, 0.05, 0.03)
        }
    }

    // Fixed work even for a 256-block span. Include the two end contacts explicitly.
    private fun nearestPoint(box: AABB, a: Vec3, b: Vec3): Vec3 {
        var lo = 0.0
        var hi = 1.0
        repeat(22) {
            val step = (hi - lo) / 3
            if (box.distanceToSqr(PowerCurve.point(a, b, lo + step)) <
                box.distanceToSqr(PowerCurve.point(a, b, hi - step))) hi -= step else lo += step
        }
        return minOf(a, b, PowerCurve.point(a, b, (lo + hi) / 2), compareBy(box::distanceToSqr))
    }
}
