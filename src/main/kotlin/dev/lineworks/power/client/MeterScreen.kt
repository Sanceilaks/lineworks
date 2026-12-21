package dev.lineworks.power.client

import dev.lineworks.power.PowerConfig
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.screens.Screen
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.world.level.block.Block
import net.neoforged.neoforge.network.PacketDistributor
import dev.lineworks.power.NodeKind
import dev.lineworks.power.StopReason
import dev.lineworks.power.bench.*
import dev.lineworks.power.block.PowerNodeBlock
import dev.lineworks.power.net.*
import java.util.Locale
import kotlin.math.roundToInt

internal class MeterScreen(private val pos: BlockPos, private val block: Block) : Screen(block.name) {
    private val node = block as? PowerNodeBlock
    private val kind = node?.kind
    private val bench = block as? BenchBlock
    private val live = ArrayDeque<Double>()
    private val samples get() = tracked[pos]?.points?.takeIf { it.isNotEmpty() } ?: live
    private lateinit var follow: Button
    private fun followLabel() = Component.literal(text(when {
        pos in tracked -> "stop"
        tracked.size >= Meter.MAX_TRACKED -> "full"
        else -> "follow"
    }))
    private var reading = CompoundTag()
    private var age = 0
    private var ticks = 0
    private var scale = 1f
    private var left = 0
    private var top = 0
    private var settings: Button? = null
    private fun text(key: String) = if (key == "full") {
        Component.translatable("meter.lineworks.full", Meter.MAX_TRACKED).string
    } else Component.translatable("meter.lineworks.$key").string
    private fun i(key: String) = reading.getInt(key)
    private fun str(key: String) = reading.getString(key)
    private fun flag(key: String) = reading.getBoolean(key)
    private fun fmt(n: Double, digits: Int = 1) = String.format(Locale.ROOT, "%.${digits}f", n)
    private fun request() = PacketDistributor.sendToServer(MeterRequest(pos))

    override fun isPauseScreen() = false
    override fun init() {
        scale = minOf(1f, width / 324f, height / 238f)
        left = (width - (316 * scale).toInt()) / 2
        top = (height - (230 * scale).toInt()) / 2
        follow = addRenderableWidget(Button.builder(followLabel()) {
            PacketDistributor.sendToServer(MeterFollow(pos, pos !in tracked))
        }.bounds(left + (223 * scale).toInt(), top + (5 * scale).toInt(),
            (86 * scale).toInt(), (18 * scale).toInt()).build())
        if (kind == NodeKind.BREAKER || bench != null) {
            settings = addRenderableWidget(Button.builder(Component.literal(text("settings"))) {
                if (bench != null) BenchPackets.open(pos, bench.source)
                else BenchPackets.showBreaker(BreakerSettings(pos, i("setting"), i("rating")))
            }.bounds(left + (223 * scale).toInt(), top + (205 * scale).toInt(),
                (86 * scale).toInt(), (19 * scale).toInt()).build())
            settings?.active = samples.isNotEmpty()
        }
        request()
    }

    override fun tick() {
        follow.message = followLabel()
        follow.active = pos in tracked || tracked.size < Meter.MAX_TRACKED
        val player = minecraft?.player
        if (player == null || !player.canInteractWithBlock(pos, 1.0) ||
            player.level().getBlockState(pos).block !== block || ++age > maxOf(60, PowerConfig.panelTicks * 3)) {
            onClose()
            return
        }
        if (++ticks % PowerConfig.panelTicks == 0) request()
    }

    private fun accept(packet: MeterReading) {
        if (packet.pos != pos) return
        reading = packet.data
        age = 0
        if (live.size >= PowerConfig.historyPoints) live.removeFirst()
        live.addLast(reading.getDouble("flow"))
        settings?.active = true
    }

    private fun details(): List<Pair<String, String>> = buildList {
        fun row(key: String, value: Any) { add(text(key) to value.toString()) }
        if (bench != null) {
            row("target", "${i("rate")} FE/t")
            row("limit", "${i("limit")} FE/t")
            row("setting", "${i("setting")} A")
            row("pattern", Component.translatable("bench.lineworks.${str("pattern")}").string)
            row("total", "${reading.getLong("total")} FE")
        } else if (flag("paired")) {
            row("order", "${i("order")} FE/t")
            row("input", "${i("in")} FE/t")
            row("output", "${i("out")} FE/t")
            row("orders", i("orders"))
            row("solves", "${i("upstream")} / ${i("local")}")
        } else {
            when (kind) {
                NodeKind.TERMINAL -> add("" to Component.translatable(str("mode")).string)
                NodeKind.TRANSFORMER -> {
                    add("" to Component.translatable(if (flag("up")) "power.step.up" else "power.step.down").string)
                    row("low", "${i("buffer")} FE")
                    row("high", "${i("high")} FE")
                }
                NodeKind.BREAKER -> {
                    row("setting", "${i("setting")} / ${i("rating")} A")
                    row("cut", "${i("setting") * 5} A")
                    if (node?.feeder == true) row("delay", "${i("delay")} / 8 t")
                }
                NodeKind.DISCONNECT -> row("switch", text(if (flag("closed")) "closed" else "open"))
                else -> Unit
            }
            row("ports", "${i("count")} / ${i("ports")}")
            row("loss", "${fmt(reading.getDouble("loss"))} FE/t")
            if (size < 5) row("network", str("net").ifEmpty { "—" })
            if (size < 5) row("nodes", i("nodes"))
            if (size < 5) row("ticks", i("solves"))
        }
    }


    override fun renderBackground(g: GuiGraphics, mouseX: Int, mouseY: Int, partial: Float) {
        super.renderBackground(g, mouseX, mouseY, partial)
        val mx = ((mouseX - left) / scale).toInt()
        val my = ((mouseY - top) / scale).toInt()
        g.pose().pushPose()
        g.pose().translate(left.toFloat(), top.toFloat(), 0f)
        g.pose().scale(scale, scale, 1f)
        fun box(x: Int, y: Int, w: Int, h: Int, color: Int) = g.fill(x, y, x + w, y + h, color or 0xFF000000.toInt())
        fun label(x: Int, y: Int, s: String, color: Int = WHITE, max: Int = 300) {
            val zoom = minOf(1f, max.toFloat() / font.width(s).coerceAtLeast(1))
            g.pose().pushPose()
            g.pose().translate(x.toFloat(), y + 4f * (1f - zoom), 0f)
            g.pose().scale(zoom, zoom, 1f)
            g.drawString(font, s, 0, 0, color, false)
            g.pose().popPose()
        }
        fun right(x: Int, y: Int, s: String, color: Int, max: Int) =
            label(x - minOf(max, font.width(s)), y, s, color, max)
        box(0, 0, 316, 230, 0x57727C)
        box(1, 1, 314, 228, 0x101C29)
        box(2, 2, 312, 24, 0x203546)
        box(2, 2, 3, 24, MINT)
        g.renderItem(block.asItem().defaultInstance, 9, 6)
        label(31, 10, title.string, WHITE, 187)

        if (live.isEmpty()) {
            label(10, 36, text("waiting"), DIM)
            g.pose().popPose()
            return
        }
        val lines = List(i("count")) { reading.getCompound("line$it") }
        val flow = live.last()
        val peak = samples.filter { it.isFinite() }.maxOrNull() ?: 0.0
        val reason = str("status")
        val problem = reason != "" && reason != StopReason.NONE.key
        val overload = lines.any { it.getDouble("amps") > it.getDouble("rated") }
        val status = when {
            age > PowerConfig.panelTicks * 2 + 5 -> text("waiting")
            flag("trip") -> text("tripped")
            problem -> Component.translatable(reason).string
            overload -> text("over")
            flow == 0.0 -> text("idle")
            else -> text("live")
        }
        val accent = if (flag("trip")) RED else if (problem || overload) GOLD else MINT
        val paired = flag("paired")
        val tier = if (paired) "${str("from")} → ${str("to")}" else str("tier")
        box(9, 33, 5, 5, accent)
        label(19, 32, status, accent, 155)
        right(307, 32, "$tier   ${pos.x}  ${pos.y}  ${pos.z}", GOLD, 134)
        box(7, 46, 147, 84, 0x09131F)
        box(158, 46, 151, 84, 0x192B3B)
        val series = when {
            paired -> if (kind == NodeKind.STATION_INPUT) "input" else "output"
            bench != null -> if (bench.source) "output" else "input"
            else -> "strongest"
        }
        label(12, 51, if (pos in tracked) text("watch") else text(series), DIM, 135)
        label(12, 63, "${flow.roundToInt()} FE/t", WHITE, 77)
        right(148, 63, "${fmt(flow * reading.getDouble("factor") / 1000, 2)} kW", MINT, 63)
        for (y in 77..113 step 12) box(12, y, 137, 1, 0x22394A)
        for (x in 12..148 step 34) box(x, 77, 1, 37, 0x22394A)
        var previous = -1
        samples.forEachIndexed { index, value ->
            val x = 148 - ((samples.size - index - 1) * 136 / (PowerConfig.historyPoints - 1))
            if (!value.isFinite()) {
                previous = -1
                return@forEachIndexed
            }
            val y = 113 - (value / peak.coerceAtLeast(1.0) * 36).roundToInt()
            if (previous != -1) box(x - 1, minOf(y, previous), 1, kotlin.math.abs(y - previous) + 1, MINT)
            box(x - 1, y, 2, 1, MINT)
            previous = y
        }
        val back = ((148 - mx) * (PowerConfig.historyPoints - 1.0) / 136).roundToInt()
        if (my in 77..113 && mx in 12..148 && back in samples.indices && samples[samples.lastIndex - back].isFinite()) {
            box(mx, 77, 1, 37, GOLD)
            label(12, 118, "-${back * (if (pos in tracked) PowerConfig.trackingTicks else PowerConfig.panelTicks)} t    ${samples[samples.lastIndex - back].roundToInt()} FE/t", GOLD, 135)
        } else label(12, 118, "${text("peak")}  ${peak.roundToInt()} FE/t", DIM, 135)
        details().forEachIndexed { idx, (key, value) ->
            label(164, 52 + idx * 13, key, DIM, 68)
            right(303, 52 + idx * 13, value, WHITE, if (key.isEmpty()) 138 else 69)
        }
        val meter = when {
            paired || kind == NodeKind.TERMINAL -> "buffer"
            kind == NodeKind.BREAKER -> "heat"
            bench != null -> "util"
            else -> "load"
        }
        val ratio = when (meter) {
            "buffer" -> i("buffer").toDouble() / i("capacity").coerceAtLeast(1)
            "heat" -> i("heat") / 100.0
            "util" -> flow / i("limit").coerceAtLeast(1)
            else -> lines.maxOfOrNull { it.getDouble("amps") / it.getDouble("rated") } ?: 0.0
        }
        val gauge = if (meter == "heat" || meter == "load") {
            if (ratio > 1.3) RED else if (ratio >= 1.0) GOLD else MINT
        } else MINT
        box(164, 118, 139, 5, 0x0C1824)
        box(164, 118, (139 * ratio.coerceIn(0.0, 1.0)).roundToInt(), 5, gauge)
        val amount = if (meter == "buffer") "   ${i("buffer")} / ${i("capacity")} FE" else ""
        label(9, 136, "${text(meter)}   ${(ratio * 100).roundToInt()}%$amount", gauge, 299)
        val selected = if (my in 147..182 && mx in 7..308) (my - 147) / 12 * 2 + (mx - 7) / 152 else -1
        lines.forEachIndexed { idx, s ->
            val x = 7 + idx % 2 * 152
            val y = 147 + idx / 2 * 12
            val amps = s.getDouble("amps")
            val rated = s.getDouble("rated")
            box(x, y, 150, 11, if (idx == selected) 0x315064 else 0x1B2F40)
            box(x, y, 2, 11, if (amps > rated) GOLD else MINT)
            label(x + 5, y + 2, "${s.getInt("port")} ${s.getString("tier")}   ${fmt(amps, 2)}/${rated.toInt()} A   ${fmt(s.getDouble("temp"))}°C", WHITE, 141)
        }
        if (bench != null) {
            label(10, 154, text("budget"), DIM, 297)
            label(10, 170, "${flow.roundToInt()} / ${i("limit")} FE/t    ·    ${i("setting")} A    ·    $tier", WHITE)
        } else if (lines.isEmpty()) label(10, 155, text("empty"), DIM)
        val selectedTier = lines.getOrNull(selected)?.getString("tier")
            ?: lines.firstOrNull()?.getString("tier")
        val spent = reading.getDouble("spent$selectedTier")
        if (spent > 0) {
            val loss = reading.getDouble("loss$selectedTier")
            val efficiency = 100.0 * (1 - loss / spent)
            label(10, 185, "${text("grid")} $selectedTier   ${spent.toInt()} → ${(spent - loss).roundToInt()} FE/t    −${fmt(loss, 2)} FE/t", DIM, 215)
            right(305, 185, "${text("eff")} ${fmt(efficiency, 2)}%", if (efficiency < 90) GOLD else MINT, 79)
        }
        val hint = when {
            flag("trip") -> "reset"
            reason == StopReason.INCOMPLETE.key -> if (kind?.station == true) "pair" else "base"
            overload -> "split"
            bench != null -> "bench"
            kind?.station == true -> "district"
            kind == NodeKind.BREAKER -> if (node?.feeder == true) "backup" else "breaker"
            kind == NodeKind.DISCONNECT -> "toggle"
            kind == NodeKind.TERMINAL -> "terminal"
            kind == NodeKind.TRANSFORMER -> "transform"
            else -> "hover"
        }
        val message = lines.getOrNull(selected)?.let {
            "${it.getInt("meters")} m   ${fmt(it.getDouble("volts"))} V   ${fmt(it.getDouble("flow"))} FE/t   ${text("loss")} ${fmt(it.getDouble("loss"), 2)} FE/t"
        } ?: text(hint)
        box(7, 196, 302, 1, 0x315064)
        val area = if (settings == null) 297 else 207
        font.split(Component.literal(message), area).take(3).forEachIndexed { idx, line ->
            g.drawString(font, line, 10, 200 + idx * 9, if (selected in lines.indices) GOLD else DIM, false)
        }
        g.pose().popPose()
    }

    companion object {
        private const val WHITE = 0xEFF8FF
        private const val DIM = 0xA7C2D3
        private const val MINT = 0x53E5C2
        private const val GOLD = 0xFFC267
        private const val RED = 0xFF796A

        private class History {
            val points = ArrayDeque<Double>()
            var last = Long.MIN_VALUE
            fun sample(time: Long, flow: Double) {
                if (last != Long.MIN_VALUE && time - last > PowerConfig.trackingTicks) {
                    repeat(((time - last) / PowerConfig.trackingTicks - 1).coerceIn(0, PowerConfig.historyPoints.toLong()).toInt()) { points.addLast(Double.NaN) }
                }
                last = time
                points.addLast(flow)
                while (points.size > PowerConfig.historyPoints) points.removeFirst()
            }
        }

        private val tracked = mutableMapOf<BlockPos, History>()
        private var dimension: net.minecraft.resources.ResourceLocation? = null
        fun clear() = tracked.clear()
        fun checkDimension() {
            val current = Minecraft.getInstance().level?.dimension()?.location()
            if (current != dimension) {
                clear()
                dimension = current
            }
        }

        fun register() {
            Meter.open = { pos ->
                val mc = Minecraft.getInstance()
                mc.level?.getBlockState(pos)?.block?.let { mc.setScreen(MeterScreen(pos.immutable(), it)) }
            }
            Meter.update = { packet ->
                val data = packet.data
                when {
                    !data.contains("active") -> (Minecraft.getInstance().screen as? MeterScreen)?.accept(packet)
                    !data.getBoolean("active") -> tracked.remove(packet.pos)
                    data.getBoolean("sample") -> tracked[packet.pos]?.sample(data.getLong("time"), data.getDouble("flow"))
                    else -> tracked.getOrPut(packet.pos) { History() }
                }
            }
        }
    }
}
