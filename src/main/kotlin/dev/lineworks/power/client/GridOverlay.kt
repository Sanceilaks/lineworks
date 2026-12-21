package dev.lineworks.power.client

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.neoforged.neoforge.network.PacketDistributor
import dev.lineworks.power.block.PowerNodeBlock
import dev.lineworks.power.net.GridInfo
import dev.lineworks.power.net.GridPulse
import dev.lineworks.power.net.InspectRequest
import java.util.UUID

object GridOverlay {
    private val direct = mutableMapOf<UUID, Int>()
    private val affected = mutableMapOf<UUID, Int>()
    private var tick = 0
    private var target: BlockPos? = null
    private var rows = emptyList<String>()
    private var received = 0

    fun clear() {
        direct.clear()
        affected.clear()
        target = null
        rows = emptyList()
    }

    fun pulse(packet: GridPulse) {
        if (packet.spans.isEmpty()) {
            direct.clear()
            affected.clear()
            return
        }
        for (id in packet.spans) {
            if (packet.direct) {
                affected.remove(id)
                direct[id] = tick
            } else {
                direct.remove(id)
                affected[id] = tick
            }
        }
    }

    fun tint(id: UUID): Int? {
        direct[id]?.let { return if (tick - it in 6..8) null else 0xFFA024 }
        affected[id]?.let { return if (tick - it in 6..8) null else 0x44EEFF }
        return null
    }

    fun info(packet: GridInfo) {
        if (packet.pos != target) return
        rows = packet.text.lines()
        received = tick
    }

    private fun aimed(mc: Minecraft): BlockPos? {
        if (!mc.debugOverlay.showDebugScreen() || mc.options.hideGui || mc.screen != null) return null
        val hit = mc.hitResult as? BlockHitResult ?: return null
        if (hit.type != HitResult.Type.BLOCK) return null
        return hit.blockPos.takeIf { mc.level?.getBlockState(it)?.block is PowerNodeBlock }
    }

    fun update() {
        tick++
        direct.values.removeIf { tick - it >= 16 }
        affected.values.removeIf { tick - it >= 16 }
        val pos = aimed(Minecraft.getInstance())
        if (target != pos) {
            target = pos
            rows = emptyList()
        }
        if (pos != null && tick % 5 == 0) PacketDistributor.sendToServer(InspectRequest(pos))
    }

    fun render(gui: GuiGraphics) {
        val mc = Minecraft.getInstance()
        if (rows.isEmpty() || tick - received > 20 || aimed(mc) != target) return
        val font = mc.font
        val width = rows.maxOf { font.width(it) } + 8
        val height = rows.size * 10 + 5
        val scale = minOf(1f, gui.guiWidth() * .65f / width, (gui.guiHeight() / 2f - 56) / height)
            .coerceAtLeast(.4f)
        val pose = gui.pose()
        pose.pushPose()
        pose.translate((gui.guiWidth() - width * scale) / 2f, gui.guiHeight() / 2f + 12, 0f)
        pose.scale(scale, scale, 1f)
        gui.fill(0, 0, width, height, 0xD0111821.toInt())
        rows.forEachIndexed { index, row ->
            val color = when {
                index == 0 -> 0xFFCA72
                '#' in row -> 0x65EBFF
                else -> 0xE0EAF2
            }
            gui.drawString(font, row, 4, 3 + index * 10, color, false)
        }
        pose.popPose()
    }
}
