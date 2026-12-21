package dev.lineworks.power.bench

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.gui.screens.Screen
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.neoforged.neoforge.network.PacketDistributor

class BenchScreen(private val pos: BlockPos, private val source: Boolean) :
    Screen(Component.translatable(if (source) "block.lineworks.programmable_source" else "block.lineworks.programmable_load")) {
    private var stats: BenchInfo? = null
    private var draft = BenchSettings()
    private lateinit var rate: EditBox
    private lateinit var amps: EditBox
    private lateinit var apply: Button
    private var ticks = 0

    private fun text(key: String, vararg args: Any) = Component.translatable("bench.lineworks.$key", *args)

    override fun isPauseScreen() = false

    override fun init() {
        val x = width / 2 - 132
        val y = height / 2 - 104
        val player = minecraft?.player ?: return
        val editable = !player.isSpectator && (player.isCreative || player.hasPermissions(2))
        val value = stats
        if (value == null) {
            PacketDistributor.sendToServer(BenchRequest(pos))
            return
        }
        fun field(at: Int, name: String, initial: Int, max: Int): EditBox {
            val box = EditBox(font, x + at, y + 42, 124, 18, text(name))
            box.setMaxLength(7)
            box.setFilter { it.isEmpty() || (it.all { c -> c in '0'..'9' } && it.toInt() <= max) }
            box.value = initial.toString()
            box.setEditable(editable)
            box.tooltip = Tooltip.create(text(name + "_hint"))
            return addRenderableWidget(box)
        }
        rate = field(2, "rate", draft.rate, 1_000_000)
        amps = field(138, "amps", draft.amps, 100_000)
        fun button(dx: Int, dy: Int, w: Int, label: Component, action: (Button) -> Unit): Button {
            val btn = Button.builder(label) { action(it) }.bounds(x+dx, y+dy, w, 20).build()
            btn.active = editable
            return addRenderableWidget(btn)
        }
        fun voltage() = text("voltage", draft.voltage.name, draft.voltage.volts.toInt())
        button(0, 68, 80, voltage()) {
            val tier = draft.voltage.next()
            draft = draft.copy(voltage = tier)
            it.message = voltage()
        }.tooltip = Tooltip.create(text("tier_hint"))
        button(84, 68, 86, text(draft.pattern.name.lowercase())) {
            draft = draft.copy(pattern = draft.pattern.next())
            it.message = text(draft.pattern.name.lowercase())
        }.tooltip = Tooltip.create(text("pattern_hint"))
        button(174, 68, 90, text(draft.signal.name.lowercase())) {
            draft = draft.copy(signal = draft.signal.next())
            it.message = text(draft.signal.name.lowercase())
        }.tooltip = Tooltip.create(text("signal_hint"))
        apply = button(0, 184, 130, text(if (editable) "apply" else "locked")) {
            val r = rate.value.toIntOrNull()
            val a = amps.value.toIntOrNull()
            if (r == null || a == null) return@button
            val next = draft.copy(rate = r, amps = a)
            PacketDistributor.sendToServer(BenchRequest(pos, next))
            draft = next
        }
        button(134, 184, 130, text("close")) { onClose() }.active = true
    }

    private inline fun <reified E : Enum<E>> E.next(): E {
        val values = enumValues<E>()
        return values[(ordinal + 1) % values.size]
    }

    override fun tick() {
        val player = minecraft?.player ?: return
        if (!player.canInteractWithBlock(pos, 1.0) || player.level().getBlockState(pos).block !is BenchBlock) {
            onClose()
            return
        }
        if (++ticks % 5 == 0) PacketDistributor.sendToServer(BenchRequest(pos))
        if (::apply.isInitialized) {
            apply.active = (player.isCreative || player.hasPermissions(2)) && !player.isSpectator &&
                rate.value.isNotEmpty() && amps.value.isNotEmpty()
        }
    }

    override fun render(gui: GuiGraphics, mouseX: Int, mouseY: Int, partial: Float) {
        super.render(gui, mouseX, mouseY, partial)
        val info = stats ?: return
        val x = width / 2 - 132
        val y = height / 2 - 104
        val accent = if (source) 0xFFBD69 else 0x61E2D6
        gui.drawString(font, title, x, y+5, accent)
        gui.drawString(font, text("rate"), x, y+28, 0xD4DFE4)
        gui.drawString(font, text("amps"), x+136, y+28, 0xD4DFE4)
        gui.drawString(font, text(if (source) "output" else "input", info.settings.voltage.name), x, y+96, accent)
        if (info.incomplete) gui.drawString(font, text("housing"), x, y+115, 0xFF8855)
        else gui.drawString(font, text("flow", info.actual, info.limit), x, y+115, 0xFFFFFF)
        gui.fill(x, y+128, x+264, y+133, 0xFF405161.toInt())
        gui.fill(x, y+128, x+264*info.actual/info.limit.coerceAtLeast(1), y+133, accent or 0xFF000000.toInt())
        gui.drawString(font, text("unused", info.limit-info.actual), x, y+142, 0xD4DFE4)
        gui.drawString(font, text("total", info.total), x, y+157, 0xD4DFE4)
    }

    override fun renderBackground(gui: GuiGraphics, mouseX: Int, mouseY: Int, partial: Float) {
        super.renderBackground(gui, mouseX, mouseY, partial)
        gui.fill(width/2-142, height/2-112, width/2+142, height/2+112, 0xF5121D27.toInt())
    }

    companion object {
        fun register() {
            BenchPackets.showBreaker = { Minecraft.getInstance().setScreen(BreakerScreen(it)) }
            BenchPackets.open = { pos, source -> Minecraft.getInstance().setScreen(BenchScreen(pos, source)) }
            BenchPackets.update = { packet ->
                val screen = Minecraft.getInstance().screen as? BenchScreen
                if (screen != null && screen.pos == packet.pos) {
                    val first = screen.stats == null
                    screen.stats = packet
                    if (first) {
                        screen.draft = packet.settings
                        screen.rebuildWidgets()
                    }
                }
            }
        }
    }
}

private class BreakerScreen(private val info: BreakerSettings) :
    Screen(Component.translatable("power.breaker.title", info.rating)) {
    private var amps = info.amps

    override fun init() {
        val x = width / 2 - 90
        val y = height / 2 - 14
        val slider = object : net.minecraft.client.gui.components.AbstractSliderButton(
            x, y, 180, 20, Component.literal("$amps A"), (amps - 1.0) / (info.rating - 1)
        ) {
            override fun updateMessage() { message = Component.literal("$amps A") }
            override fun applyValue() { amps = 1 + Math.round(value * (info.rating - 1)).toInt() }
        }
        addRenderableWidget(slider)
        addRenderableWidget(Button.builder(Component.translatable("gui.done")) {
            PacketDistributor.sendToServer(BreakerSettings(info.pos, amps, info.rating))
            onClose()
        }.bounds(x, y + 42, 180, 20).build())
    }

    override fun render(gui: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        super.render(gui, mouseX, mouseY, partialTick)
        gui.drawCenteredString(font, title, width / 2, height / 2 - 32, 0xFFFFFF)
        gui.drawCenteredString(font, Component.translatable("power.breaker.hint", amps * 5),
            width / 2, height / 2 + 12, 0xFFCC77)
    }

    override fun isPauseScreen() = false
}
