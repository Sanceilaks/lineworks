package dev.lineworks.power.compat

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.world.phys.Vec2
import snownee.jade.api.ui.Element
import dev.lineworks.power.Voltage
import dev.lineworks.power.client.ClientPowerCache
import dev.lineworks.power.network.PowerSpan
import kotlin.math.roundToInt

/** Шкалы показывают наиболее нагруженный пролёт каждого класса у выбранного блока. */
internal class PowerPanel(private val data: CompoundTag, root: BlockPos, details: Boolean) : Element() {
    private val rows = Voltage.entries.mapNotNull { tier ->
        data.getIntArray(tier.serializedName).takeIf { it.size == 10 }?.let { tier to it }
    }
    private val terminal = data.contains("mode")
    private val transformer = data.contains("step")
    private val graph = if (details) Circuit(root) else null
    private val width = 158
    private val base = (if (data.contains("setting")) 39 else 28) + rows.size * 49 + (if (terminal) 20 else 0) + (if (transformer) 10 else 0)
    private val height = base + (graph?.height ?: 0)
    private val font get() = Minecraft.getInstance().font

    override fun getSize() = Vec2(width.toFloat(), height.toFloat())

    override fun render(gui: GuiGraphics, x: Float, y: Float, maxX: Float, maxY: Float) {
        gui.pose().pushPose()
        gui.pose().translate(x, y, 0f)
        try {
            gui.fill(0, 1, width, height - 1, 0xEF101923.toInt())
            val active = rows.any { it.second[0] > 0 }
            val status = data.getString("status")
            val alert = status != "power.stop.none"
            val color = when {
                alert -> 0xFFEDAD66.toInt()
                active -> 0xFF65E5BD.toInt()
                else -> 0xFF9CB1C4.toInt()
            }
            gui.fill(5, 6, 9, 10, color)
            val state = if (alert || active) status else "power.info.idle"
            gui.drawString(font, Component.translatable(state), 13, 4, color, false)
            var top = 15
            for ((tier, reading) in rows) {
                val (flow, limit) = reading
                val heatColor = when {
                    flow >= limit * PowerSpan.WARNING -> 0xFFFF704D.toInt()
                    flow >= limit * PowerSpan.CAUTION -> 0xFFFFBD66.toInt()
                    else -> null
                }
                val tint = if (flow > limit) heatColor ?: tier.tint() else tier.tint()
                val nominal = Component.translatable("power.panel.nominal", tier.volts.toInt(), limit / 100)
                val ports = Component.translatable("power.panel.ports", reading[6], reading[7])
                gui.drawString(font, nominal, 5, top, tier.tint(), false)
                gui.drawString(font, ports, width - 5 - font.width(ports), top,
                    if (reading[6] == reading[7]) 0xEDAD66 else 0xACBFD0, false)
                top += 11
                val value = Component.translatable("power.panel.rate", flow / 100.0, limit / 100)
                val volts = Component.translatable("power.panel.volts", reading[2] / 10.0)
                gui.drawString(font, volts, 5, top, tint, false)
                gui.drawString(font, value, width - 5 - font.width(value), top, 0xE8F1F8, false)
                val filled = (flow * 25.0 / limit.coerceAtLeast(1)).roundToInt().coerceIn(0, 25)
                for (i in 0 until 25) {
                    val left = 5 + i * 6
                    gui.fill(left, top + 9, left + 5, top + 12, if (i < filled) tint else 0xFF304050.toInt())
                }
                val power = Component.translatable("power.panel.watts", reading[3], reading[4] / 10.0)
                val temperature = "${reading[5]} °C"
                gui.drawString(font, power, 5, top + 14, 0xACBFD0, false)
                gui.drawString(font, temperature, width - 5 - font.width(temperature), top + 14,
                    heatColor ?: 0xCAD9E4, false)
                val flowFE = Component.translatable("power.panel.fe_rate", reading[8])
                val lossFE = Component.translatable("power.panel.fe_loss", reading[9] / 10.0)
                gui.drawString(font, flowFE, 5, top + 25, 0x88EAC2, false)
                gui.drawString(font, lossFE, width - 5 - font.width(lossFE), top + 25, 0xACBFD0, false)
                top += 38
            }
            if (data.contains("setting")) {
                gui.drawString(font, Component.translatable("power.breaker.panel", data.getInt("setting"),
                    data.getInt("heat")), 5, top, 0xFFCC77, false)
                top += 11
            }
            if (terminal) {
                gui.drawString(font, Component.translatable(data.getString("mode")), 5, top, 0x88DADF, false)
                gui.drawString(font, Component.translatable("power.info.buffer", data.getInt("energy")), 5, top + 10, 0xCAD9E4, false)
                top += 20
            }
            if (transformer) {
                gui.drawString(font, Component.translatable(data.getString("step")), 5, top, 0x88DADF, false)
                top += 10
            }
            val lines = Component.translatable("power.info.lines", data.getInt("count"), data.getInt("meters"))
            gui.drawString(font, lines, 5, top, 0xACBFD0, false)
            val hint = Component.translatable(if (graph == null) "power.panel.expand" else "power.panel.local")
            if (font.width(lines) + font.width(hint) < width - 12) {
                gui.drawString(font, hint, width - 5 - font.width(hint), top, 0x86D9DC, false)
            }
            graph?.draw(gui, base)
        } finally {
            gui.pose().popPose()
        }
    }
}

private fun Voltage.tint() = when (this) {
    Voltage.LV -> 0xFFFFAA65.toInt()
    Voltage.MV -> 0xFF61D6D1.toInt()
    Voltage.HV -> 0xFFC6AEFF.toInt()
    Voltage.EHV -> 0xFFFFCB67.toInt()
}

/** Слева выбранный блок, дальше — соседи по числу пролётов, а не по координатам мира. */
private class Circuit(private val root: BlockPos) {
    private data class Edge(val a: BlockPos, val b: BlockPos, val tier: Voltage, val open: Boolean)
    private val edges = mutableListOf<Edge>()
    private val columns = mutableListOf(listOf(root))
    private val seen = mutableSetOf(root)
    private val more = mutableSetOf<BlockPos>()
    val height: Int

    init {
        val adjacent = mutableMapOf<BlockPos, MutableList<Edge>>()
        for (span in ClientPowerCache.spans.values) {
            val edge = Edge(BlockPos(span.ax, span.ay, span.az), BlockPos(span.bx, span.by, span.bz), span.voltage, span.open)
            adjacent.getOrPut(edge.a) { mutableListOf() }.add(edge)
            adjacent.getOrPut(edge.b) { mutableListOf() }.add(edge)
        }
        while (true) {
            val next = mutableListOf<BlockPos>()
            for (pos in columns.last()) {
                for (edge in adjacent[pos].orEmpty()) {
                    val other = if (edge.a == pos) edge.b else edge.a
                    if (other !in seen) {
                        if (columns.size >= 8 || next.size >= 3) {
                            more.add(pos)
                            continue
                        }
                        seen.add(other)
                        next.add(other)
                    }
                    if (edge !in edges) edges.add(edge)
                }
            }
            if (next.isEmpty()) break
            columns.add(next)
        }
        height = columns.maxOf { it.size } * 17 + 4
    }

    fun draw(gui: GuiGraphics, top: Int) {
        val coords = mutableMapOf<BlockPos, Pair<Int, Int>>()
        for ((col, nodes) in columns.withIndex()) {
            val x = 79 + (2 * col - columns.lastIndex) * 10
            nodes.forEachIndexed { i, pos -> coords[pos] = x to top + height / 2 + (2 * i - nodes.lastIndex) * 8 }
        }
        for (edge in edges) {
            val (x, y) = coords.getValue(edge.a)
            val (u, v) = coords.getValue(edge.b)
            val steps = maxOf(kotlin.math.abs(u - x), kotlin.math.abs(v - y), 1)
            for (i in 0..steps) {
                if (edge.open && i % 5 >= 3) continue
                val px = x + (u - x) * i / steps
                val py = y + (v - y) * i / steps
                gui.fill(px, py, px + 2, py + 2, if (edge.open) 0xFFEF8066.toInt() else edge.tier.tint())
            }
        }
        val level = Minecraft.getInstance().level ?: return
        for ((pos, point) in coords) {
            val (x, y) = point
            gui.fill(x - 7, y - 7, x + 7, y + 7, if (pos == root) 0xFF64E3CA.toInt() else 0xFF496175.toInt())
            gui.fill(x - 6, y - 6, x + 6, y + 6, 0xFF1B2936.toInt())
            val stack = level.getBlockState(pos).block.asItem().defaultInstance
            if (stack.isEmpty || pos in more) {
                gui.drawString(Minecraft.getInstance().font, if (pos in more) "+" else "?", x - 3, y - 4, 0xFFFFFF, false)
            } else {
                gui.pose().pushPose()
                gui.pose().translate((x - 6).toFloat(), (y - 6).toFloat(), 0f)
                gui.pose().scale(.75f, .75f, 1f)
                gui.renderItem(stack, 0, 0)
                gui.pose().popPose()
            }
        }
    }
}
