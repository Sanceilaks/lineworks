package dev.lineworks.power.client

import net.createmod.catnip.math.Pointing
import net.createmod.ponder.api.PonderPalette
import net.createmod.ponder.api.element.PonderSceneElement
import net.createmod.ponder.api.level.PonderLevel
import net.createmod.ponder.api.registration.PonderPlugin
import net.createmod.ponder.api.registration.PonderSceneRegistrationHelper
import net.createmod.ponder.api.registration.PonderTagRegistrationHelper
import net.createmod.ponder.api.scene.SceneBuilder
import net.createmod.ponder.api.scene.SceneBuildingUtil
import net.createmod.ponder.foundation.PonderIndex
import net.createmod.ponder.foundation.PonderScene
import net.createmod.ponder.foundation.element.PonderElementBase
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.RenderType
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.levelgen.structure.BoundingBox
import dev.lineworks.MOD_ID
import dev.lineworks.id
import dev.lineworks.power.PowerRegistry as Parts
import dev.lineworks.power.TerminalMode
import dev.lineworks.power.Voltage
import dev.lineworks.power.block.PowerNodeBlock
import dev.lineworks.power.block.PowerNodeBlockEntity
import dev.lineworks.power.item.SpoolItem

internal object PowerPonder : PonderPlugin {
    private val grid = id("electricity")
    private val spools = "copper_spool insulated_spool transmission_spool"
    private val bench = "programmable_source programmable_load"
    private val mv = "terminal_mv breaker_mv disconnect_mv junction_box_mv"
    private val hv = "terminal_hv breaker_hv disconnect_hv junction_box_hv"
    private val transformers = "transformer_lv transformer_mv"

    // Сохраняем ключи уже переведённых уроков независимо от порядка в меню.
    private val chapters = linkedMapOf(
        17 to "ehv_spool ehv_wire terminal_ehv transformer_hv traverse_ehv breaker_ehv feeder_ehv junction_box_ehv disconnect_ehv station_input_ehv station_output_ehv transmission_spool",
        15 to "station_input_hv station_input_mv station_output_hv station_output_mv station_output_lv $transformers $spools hv_bus hv_winding",
        16 to "station_input_hv station_input_mv station_output_hv station_output_mv station_output_lv feeder_lv feeder_mv feeder_hv breaker breaker_mv breaker_hv hv_relay",
        8 to "$spools $transformers terminal copper_wire insulated_wire transmission_wire empty_spool $mv $hv",
        13 to "$transformers $bench hv_radiator hv_winding hv_bushing",
        14 to "$hv traverse transmission_spool hv_bushing hv_lattice hv_radiator hv_bus hv_relay hv_drive hv_winding",
        0 to "terminal $spools copper_wire terminal_stand",
        1 to "junction_box terminal copper_spool disconnect breaker",
        2 to "disconnect breaker copper_spool",
        3 to "insulator cutters empty_spool copper_spool",
        4 to "$transformers suspension_insulator insulated_wire $spools junction_box",
        9 to "$transformers $spools terminal junction_box breaker",
        5 to "$transformers traverse $spools transmission_wire",
        10 to "$bench $mv terminal_hv insulated_spool",
        11 to "$bench $transformers $mv terminal breaker copper_spool",
        12 to "$bench $hv transmission_spool",
        6 to "terminal disconnect breaker junction_box $transformers $spools",
        7 to "terminal terminal_stand terminal_mv terminal_hv"
    )

    fun register() = PonderIndex.addPlugin(this)
    override fun getModId() = MOD_ID

    override fun registerTags(helper: PonderTagRegistrationHelper<ResourceLocation>) {
        helper.registerTag(grid).item(Parts.TRANSFORMER_MV.get(), true, false)
            .title("Electrical engineering").description("From the first motor to a high-voltage line.")
            .addToIndex().register()
        chapters.values.flatMap { it.split(' ') }.distinct().forEach { helper.addTagToComponent(id(it), grid) }
    }

    override fun registerScenes(helper: PonderSceneRegistrationHelper<ResourceLocation>) {
        chapters.forEach { (chapter, items) ->
            val structure = when (chapter) {
                9 -> "booth"
                4, 5, 8, 10, 11, 12, 14, 15, 16, 17 -> "substation"
                else -> "workshop"
            }
            helper.forComponents(items.split(' ').map(::id)).addStoryBoard(id(structure), { scene, util ->
                Workshop(scene, util, if (structure == "workshop") 11 else 17).teach(chapter)
            }, grid)
        }
    }
}

/** У каждой демонстрации свои провода. Перемотка сцены не меняет клиентский снимок реальной сети. */
private class DemoLine(
    val a: BlockPos, val b: BlockPos, val voltage: Voltage, val scene: PonderScene,
    private val aPort: Int, private val bPort: Int
) : PonderElementBase(), PonderSceneElement {
    private val start = scene.currentTime
    var running = false
    var reverse = false
    var open = false

    override fun renderFirst(world: PonderLevel, buffers: MultiBufferSource, gui: GuiGraphics, partial: Float) = Unit
    override fun renderLayer(world: PonderLevel, buffers: MultiBufferSource, layer: RenderType, gui: GuiGraphics, partial: Float) = Unit
    override fun renderLast(world: PonderLevel, buffers: MultiBufferSource, gui: GuiGraphics, partial: Float) {
        val age = scene.currentTime - start + partial.toDouble()
        val progress = (age / 16).coerceIn(0.0, 1.0)
        val pulse = if (running && !open && progress == 1.0) (age % 25) / 25 else -1.0
        WireRenderer.tutorial(buffers.getBuffer(RenderType.debugQuads()), gui.pose().last().pose(),
            world, a, b, voltage, progress, if (reverse && pulse >= 0) 1.0 - pulse else pulse, open, aPort, bPort)
    }
}

private class Workshop(val scene: SceneBuilder, val util: SceneBuildingUtil, val size: Int) {
    private val z = size / 2
    private val source = BlockPos(2, 2, z)
    private val sink = BlockPos(size - 3, 2, z)
    private val middle = BlockPos(z, 2, z)
    private val world = scene.world()
    private val motors = mutableListOf<BlockPos>()
    private val highSide = mutableMapOf<BlockPos, Voltage>()
    private val nextSocket = mutableMapOf<BlockPos, Int>()
    private val wrench = BuiltInRegistries.ITEM.get(ResourceLocation.parse("create:wrench")).defaultInstance

    private fun block(name: String, fallback: Block) =
        BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(name)).orElse(fallback)

    /**
     * В большинстве уроков шаблон содержит только пол на y=0.
     * Ponder записывает блок лишь внутри текущих границ и расширяет их уже поставленным блоком.
     * Пока высота равна нулю, машины и клеммы выше пола молча отбрасываются, а провод рисуется сам.
     */
    private fun openVolume() {
        scene.addInstruction { ponder ->
            val world = ponder.world
            val bounds = world.bounds
            world.setBounds(
                BoundingBox(
                    bounds.minX(), bounds.minY(), bounds.minZ(),
                    bounds.maxX(), maxOf(bounds.maxY(), 7), bounds.maxZ()
                )
            )
        }
    }

    private fun place(pos: BlockPos, block: Block, facing: Direction = Direction.NORTH, mast: Int = 0,
                      mode: TerminalMode? = null, stepUp: Boolean = true) {
        when (block) {
            Parts.TRANSFORMER_LV.get() -> highSide[pos] = Voltage.MV
            Parts.TRANSFORMER_MV.get() -> highSide[pos] = Voltage.HV
            Parts.TRANSFORMER_HV.get() -> highSide[pos] = Voltage.EHV
        }
        var state = block.defaultBlockState()
        if (state.hasProperty(BlockStateProperties.FACING)) state = state.setValue(BlockStateProperties.FACING, facing)
        if (mast != 0) state = state.setValue(PowerNodeBlock.MAST, mast)
        if (mode != null) state = state.setValue(PowerNodeBlock.MODE, mode)
        if (state.hasProperty(PowerNodeBlock.STEP_UP)) state = state.setValue(PowerNodeBlock.STEP_UP, stepUp)
        world.setBlock(pos, state, false)
        world.showSection(util.select().position(pos), Direction.DOWN)
        scene.idle(5)
    }

    private fun mount(pos: BlockPos, block: Block, mast: Int = 0, facing: Direction = Direction.NORTH, stepUp: Boolean = true) {
        for (y in 1 until pos.y) place(BlockPos(pos.x, y, pos.z), Blocks.POLISHED_DEEPSLATE)
        place(pos, block, facing, mast, stepUp = stepUp)
    }

    private fun machine(contact: BlockPos, generator: Boolean) {
        val side = if (generator) Direction.WEST else Direction.EAST
        val pos = contact.relative(side)
        val name = if (generator) "alternator" else "electric_motor"
        place(pos.below(), Blocks.WAXED_CUT_COPPER)
        place(pos, block("createaddition:$name", Blocks.IRON_BLOCK), side)
        val shaft = pos.relative(side)
        place(shaft, block(if (generator) "create:creative_motor" else "create:shaft", Blocks.IRON_BLOCK), side.opposite)
        if (!generator) {
            world.modifyBlock(shaft, { state ->
                if (state.hasProperty(BlockStateProperties.AXIS)) state.setValue(BlockStateProperties.AXIS, Direction.Axis.X) else state
            }, false)
            motors.add(pos)
            motors.add(shaft)
        } else speed(listOf(pos, shaft), 32f)
        place(contact, Parts.TERMINAL.get(), side,
            mode = if (generator) TerminalMode.FROM_MACHINE else TerminalMode.TO_MACHINE)
    }

    private fun speed(positions: List<BlockPos>, rpm: Float) {
        positions.forEach { pos ->
            world.modifyBlockEntityNBT(util.select().position(pos), BlockEntity::class.java, { it.putFloat("Speed", rpm) })
        }
    }

    private fun power(on: Boolean, target: BlockPos = motors.firstOrNull() ?: sink) {
        scene.addInstruction { p -> p.forEach(DemoLine::class.java) { it.running = on; it.open = !on } }
        speed(motors, if (on) 32f else 0f)
        if (on) scene.effects().indicateSuccess(target)
    }

    private fun note(pos: BlockPos, text: String, color: PonderPalette = PonderPalette.WHITE) {
        scene.overlay().showText(106).text(text).colored(color).pointAt(pos.center).placeNearTarget().attachKeyFrame()
        scene.idle(110)
    }

    private fun click(pos: BlockPos, stack: ItemStack = ItemStack.EMPTY) {
        val input = scene.overlay().showControls(pos.center, Pointing.DOWN, 20).rightClick()
        if (!stack.isEmpty) input.withItem(stack)
        scene.idle(22)
    }

    private fun wire(a: BlockPos, b: BlockPos, tier: Voltage = Voltage.LV, explain: Boolean = false) {
        if (explain) {
            val spool = when (tier) {
                Voltage.LV -> Parts.COPPER_SPOOL
                Voltage.MV -> Parts.INSULATED_SPOOL
                Voltage.HV -> Parts.TRANSMISSION_SPOOL
                Voltage.EHV -> Parts.EHV_SPOOL
            }
            click(a, SpoolItem.filled(spool.get()))
            click(b, SpoolItem.filled(spool.get()))
        }
        // Порты 0..3 относятся к низкой стороне трансформатора, 4..5 к высокой.
        fun port(pos: BlockPos): Int {
            highSide[pos]?.let { return if (tier == it) 4 else 0 }
            val index = nextSocket.getOrDefault(pos, 0)
            nextSocket[pos] = index + 1
            return index
        }
        val aPort = port(a)
        val bPort = port(b)
        scene.addInstruction { p -> p.addElement(DemoLine(a, b, tier, p, aPort, bPort).also { it.isVisible = true }) }
        scene.idle(18)
    }

    fun teach(chapter: Int) {
        val titles = listOf("Your first motor", "Sharing power", "Switches and protection", "Routing and cutting",
            "Changing voltage", "High-voltage transmission", "Finding a fault", "Terminal modes and storage",
            "Start here: choosing a spool", "Building a workshop substation",
            "Testing FE machines at medium voltage", "Sharing a transformer across feeders",
            "Why a 100,000 FE/t trunk trips", "Building a power unit", "High-voltage switchyard",
            "A substation for each district", "Keeping a fault local", "Long-distance transmission at 8192 V")
        scene.title("power_$chapter", titles[chapter])
        scene.configureBasePlate(0, 0, size)
        scene.scaleSceneView(if (size == 17) .48f else .72f)
        openVolume()
        scene.showBasePlate()
        scene.idle(8)
        when (chapter) {
            8 -> basics()
            9 -> booth()
            10 -> testBench()
            11 -> feeders()
            12 -> overload()
            13 -> housing()
            14 -> yard()
            15 -> district()
            16 -> protection()
            17 -> longDistance()
            else -> motorLesson(chapter)
        }
        scene.markAsFinished()
    }

    private fun cabinet(pos: BlockPos, middle: String, top: String) {
        place(pos.below(2), Blocks.POLISHED_BLACKSTONE)
        place(pos.below(), Parts.module(middle))
        place(pos, block("lineworks:$top", Blocks.IRON_BLOCK))
    }

    private fun district() {
        val input = BlockPos(7, 3, 8)
        val output = input.east()
        val supply = BlockPos(2, 3, 8)
        val load = BlockPos(14, 3, 8)
        cabinet(input, "winding", "station_input_hv")
        note(input, "Stack polished blackstone, a winding and the HV input. This cabinet faces north.")
        cabinet(output, "bus", "station_output_mv")
        note(output, "Next to it on the east, stack polished blackstone, a bus and the MV output. Face both north.")
        cabinet(supply, "relay", "feeder_hv")
        wire(supply, input, Voltage.HV, true)
        note(input, "Connect the trunk to the input. HV to MV and MV to LV step down one tier.")
        cabinet(load, "relay", "feeder_mv")
        wire(output, load, Voltage.MV, true)
        power(true, output)
        note(output, "Start a new line at the output. Never bridge the two cabinets with wire.", PonderPalette.GREEN)
        note(input, "Match both tiers for a distribution point. HV to HV or MV to MV keeps voltage unchanged.")
        note(output, "The buffer covers brief starts. Sustained loads change the trunk request. F3 shows both networks.")
    }

    private fun longDistance() {
        val left = BlockPos(4, 3, 8)
        val right = BlockPos(12, 3, 8)
        for (pos in listOf(left, right)) {
            for (dx in -1..1) for (dz in -1..1) {
                for (dy in -2..-1) place(pos.offset(dx, dy, dz),
                    dev.lineworks.power.block.IndustrialHousing.part(dx, dy, dz))
            }
            place(pos, Parts.TRANSFORMER_HV.get(), stepUp = pos == left)
        }
        note(left, "EHV carries 80 A at 8,192 V or 524,288 FE/t. Spans reach 256 blocks. Current is a quarter of HV at equal power.")
        wire(left, right, Voltage.EHV, true)
        power(true, right)
        note(right, "At rated current, 100 blocks cost 35% on HV and 4% on EHV. Step down at the load. Each conversion costs 1%.")
        note(left, "Sneak and right-click with an empty hand. Hover a wire to see its circuit efficiency. Track keeps a client graph.")
    }

    private fun protection() {
        val bus = BlockPos(4, 3, 8)
        cabinet(bus.west(), "winding", "station_input_mv")
        cabinet(bus, "bus", "station_output_lv")
        note(bus, "Two workshops share this LV output. Give each its own feeder.")
        for (z in listOf(5, 11)) {
            val feeder = BlockPos(7, 3, z)
            cabinet(feeder, "relay", "feeder_lv")
            wire(bus, feeder)
            val breaker = BlockPos(10, 3, z)
            mount(breaker, Parts.BREAKER.get())
            wire(feeder, breaker)
            val end = BlockPos(13, 2, z)
            machine(end, false)
            wire(breaker, end)
        }
        power(true, bus)
        note(BlockPos(7, 3, 5), "Each feeder stacks polished blackstone, a relay and a line cell. Connect only one branch per cell.")
        val fault = BlockPos(10, 3, 5)
        note(fault, "Set the local breaker below the feeder rating. Start motors one at a time to avoid overlapping peaks.")
        world.modifyBlock(fault, { it.setValue(PowerNodeBlock.OPEN, true) }, false)
        scene.addInstruction { p -> p.forEach(DemoLine::class.java) {
            if (it.b.z == 5) { it.running = false; it.open = true }
        } }
        speed(motors.filter { it.z == 5 }, 0f)
        note(fault, "An overload trips the local breaker. The delayed feeder backs it up if the fault persists.", PonderPalette.RED)
        scene.effects().indicateSuccess(BlockPos(14, 2, 11))
        note(BlockPos(10, 3, 11), "The other workshop keeps running. A prolonged shortage at the shared input can still affect both.", PonderPalette.GREEN)
    }

    private fun motorLesson(chapter: Int) {
        machine(source, true)
        if (chapter == 0) note(source, "Attach a 128 V terminal with two sockets to the generator. The amber arrow points to the wire.")
        machine(sink, false)
        when (chapter) {
            0 -> {
                note(sink, "Use a wrench until the blue arrow points into the motor. A stand alone cannot exchange energy.")
                note(source, "Right-click both terminals with a filled copper spool.")
                wire(source, sink, explain = true)
                power(true)
                note(sink, "With generation and demand, the motor turns. No transformer is needed.", PonderPalette.GREEN)
            }
            1 -> distribution()
            2 -> {
                val breaker = middle.west()
                val knife = middle.east()
                mount(breaker, Parts.BREAKER.get())
                mount(knife, Parts.DISCONNECT.get())
                wire(source, breaker)
                wire(breaker, knife)
                wire(knife, sink)
                power(true)
                note(knife, "Right-click the switch with an empty hand to disconnect the motor.")
                click(knife)
                world.cycleBlockProperty(knife, PowerNodeBlock.OPEN)
                power(false)
                note(knife, "The wires stay in place. A redstone signal can also open the switch.", PonderPalette.RED)
                click(knife)
                world.cycleBlockProperty(knife, PowerNodeBlock.OPEN)
                power(true)
                note(breaker, "Sneak and right-click with an empty hand. Set the LV breaker to 1–5 A in Settings.")
                note(breaker, "Choose 3 A. At 5 A the wire is within rating but the breaker trips after a delay. At 15 A it trips instantly.")
                note(breaker, "Reduce the load and reset with a wrench. The breaker cools gradually. A second overload trips a warm breaker sooner.")
            }
            3 -> {
                val post = middle.above(2)
                mount(post, Parts.INSULATOR.get())
                note(post, "Use insulators to clear obstacles. A copper span reaches up to 32 blocks by default.")
                wire(source, post)
                wire(post, sink)
                power(true)
                note(sink, "Click an endpoint twice with cutters: first select the span, then confirm.")
                repeat(2) { click(sink, Parts.CUTTERS.get().defaultInstance) }
                scene.addInstruction { p -> p.forEach(DemoLine::class.java) { if (it.b == sink) it.isVisible = false } }
                speed(motors, 0f)
                scene.idle(25)
            }
            4, 5 -> substation(chapter == 5)
            6 -> {
                mount(middle, Parts.DISCONNECT.get())
                world.cycleBlockProperty(middle, PowerNodeBlock.OPEN)
                wire(source, middle)
                wire(middle, sink)
                power(false)
                note(sink, "No power? Check generation, terminal modes and whether the motor needs energy.")
                scene.overlay().showOutline(PonderPalette.RED, "fault", util.select().position(middle), 106)
                note(middle, "With Jade, hold Shift while looking at a node. A dashed red link means an open circuit.", PonderPalette.RED)
                click(middle)
                world.cycleBlockProperty(middle, PowerNodeBlock.OPEN)
                power(true)
                note(source, "Check the arrows: amber points to the wire at the generator, blue to the motor.", PonderPalette.GREEN)
            }
            7 -> terminalModes()
        }
    }

    private fun distribution() {
        val breaker = middle.west(2)
        mount(breaker, Parts.BREAKER.get())
        wire(source, breaker)
        note(breaker, "Protect the incoming line with a circuit breaker before the split.")
        mount(middle, Parts.JUNCTION.get())
        wire(breaker, middle)
        note(middle, "A junction box has four 128 V sockets. One incoming wire leaves up to three branches.")
        machine(sink.north(3), false)
        val first = middle.east()
        val second = first.north(3)
        for (knife in listOf(first, second)) {
            mount(knife, Parts.DISCONNECT.get())
            wire(middle, knife)
            wire(knife, if (knife == first) sink else sink.north(3))
        }
        power(true)
        speed(motors, 256f)
        note(breaker, "The incoming wire carries the sum of all branch currents. More sockets do not raise its limit.")
        scene.overlay().showOutline(PonderPalette.RED, "inrush", util.select().position(breaker), 106)
        note(breaker, "Two motors at 256 RPM draw nearly 10 A even after startup. Give each a separate LV feed.", PonderPalette.RED)
        for (knife in listOf(first, second)) {
            click(knife)
            world.cycleBlockProperty(knife, PowerNodeBlock.OPEN)
        }
        power(false)
        note(second, "Put a disconnect on each branch. Start with both open and the main breaker closed.")
        click(first)
        world.cycleBlockProperty(first, PowerNodeBlock.OPEN)
        scene.addInstruction { p -> p.forEach(DemoLine::class.java) {
            it.open = it.a == second || it.b == second
            it.running = !it.open
        } }
        speed(motors.take(2), 256f)
        note(first, "Close the first switch. Watch the incoming current in Jade until it settles. A charged motor needs less starting current.")
        click(second)
        world.cycleBlockProperty(second, PowerNodeBlock.OPEN)
        power(true)
        speed(motors, 256f)
        note(second, "Now start the second motor. Only one motor starts at a time. If running current stays high, use separate feeds.", PonderPalette.GREEN)
        note(breaker, "Warnings wait six ticks. The wire heats immediately and five times the breaker setting trips it on the first tick.")
        val extra = middle.south(3)
        mount(extra, Parts.JUNCTION.get())
        wire(middle, extra)
        note(extra, "Need more branches? Use the third branch to feed another box.")
        for (motor in listOf(sink.south(2), sink.south(4))) {
            machine(motor, false)
            wire(extra, motor)
        }
        power(true)
    }

    private fun terminalModes() {
        mount(middle, Parts.JUNCTION.get())
        wire(source, middle)
        wire(middle, sink)
        power(true)
        val contact = middle.south(3)
        mount(contact.west(), block("createaddition:modular_accumulator", Blocks.COPPER_BLOCK))
        place(contact, Parts.TERMINAL.get(), Direction.WEST, mode = TerminalMode.OFF)
        wire(middle, contact)
        note(contact, "Right-click a terminal with a wrench to change modes. A grey cross means no exchange with the machine.")
        fun storageFlow(mode: TerminalMode, discharge: Boolean) {
            scene.addInstruction { p ->
                p.forEach(DemoLine::class.java) { line ->
                    if (line.b == contact) {
                        line.running = mode != TerminalMode.OFF
                        line.reverse = discharge
                    }
                    if (line.a == source) line.running = !discharge
                }
            }
            speed(listOf(source.west(), source.west(2)), if (discharge) 0f else 32f)
        }
        fun switch(mode: TerminalMode, text: String) {
            click(contact, wrench)
            world.modifyBlock(contact, { it.setValue(PowerNodeBlock.MODE, mode) }, false)
            storageFlow(mode, mode == TerminalMode.FROM_MACHINE)
            if (mode == TerminalMode.BOTH) {
                scene.idle(35)
                storageFlow(mode, true)
            }
            note(contact, text)
        }
        switch(TerminalMode.FROM_MACHINE, "Amber arrow to the wire: the machine supplies power, like the generator.")
        switch(TerminalMode.TO_MACHINE, "Blue arrow to the machine: it receives power, like the motor.")
        switch(TerminalMode.BOTH, "Both arrows: the accumulator stores surplus energy and supplies it when generation falls short.")
        switch(TerminalMode.OFF, "The grey cross disconnects the accumulator. The motor keeps running.")
    }

    private fun stepDown(pos: BlockPos) {
        click(pos, wrench)
        world.modifyBlock(pos, { it.setValue(PowerNodeBlock.STEP_UP, false) }, false)
    }

    private fun basics() {
        machine(source, true)
        note(source.west(), "A spinning shaft turns the alternator. It produces electrical energy measured in FE.")
        machine(sink, false)
        note(sink.east(), "The motor consumes FE to turn its shaft. Put a terminal on each machine's energy port.")
        note(source, "Volts (V) tell you which contacts match. Amps (A) tell you how heavily the wire is loaded.")
        note(source, "Match both terminals to the wire. Here we use LV terminals at 128 V. MV and HV have their own terminals.")
        wire(source, sink, explain = true)
        power(true)
        note(sink, "Copper carries 5 A or 512 FE/t at 128 V. Spans reach 32 blocks. Allow for losses.")
        val mvA = source.east(2).north(4)
        val mvB = sink.west(2).north(4)
        mount(mvA, Parts.TRANSFORMER_LV.get())
        mount(mvB, Parts.TRANSFORMER_LV.get(), facing = Direction.SOUTH, stepUp = false)
        wire(mvA, mvB, Voltage.MV, true)
        note(mvA, "Use insulated MV wire between workshops. At 512 V it carries 10 A or 4,096 FE/t across spans of up to 64 blocks.")
        val hvA = source.east(2).south(4)
        val hvB = sink.west(2).south(4)
        mount(hvA, Parts.TRANSFORMER_MV.get(), 4)
        mount(hvB, Parts.TRANSFORMER_MV.get(), 2, stepUp = false)
        wire(hvA, hvB, Voltage.HV, true)
        note(hvA, "HV wire carries 40 A at 2,048 V or 65,536 FE/t across spans of up to 128 blocks.")
        note(sink, "Start with Your first motor. For longer routes, learn how to change voltage before building a substation.", PonderPalette.GREEN)
    }

    private fun booth() {
        machine(source, true)
        val up = source.east(2)
        mount(up, Parts.TRANSFORMER_LV.get())
        wire(source, up, explain = true)
        note(up, "At the generator, feed 128 V into an LV/MV transformer. Leave its arrow pointing up.")
        world.showSection(util.select().fromTo(8, 1, 6, 12, 5, 10), Direction.DOWN)
        scene.idle(20)
        val down = middle.east()
        val breaker = down.east()
        val box = breaker.east()
        mount(down, Parts.TRANSFORMER_LV.get())
        note(down, "At the workshop, leave room for three devices. Set the empty transformer to step down first.")
        stepDown(down)
        wire(up, down, Voltage.MV, true)
        note(down, "The insulated line brings in 512 V. The down arrow gives you 128 V for the workshop.")
        mount(breaker, Parts.BREAKER.get())
        wire(down, breaker, explain = true)
        note(breaker, "Switch back to copper. Put the breaker before the split to protect the shared feed.")
        mount(box, Parts.JUNCTION.get())
        wire(breaker, box)
        note(box, "Feed the junction box. One socket is taken, leaving three for workshop circuits.")
        for (motor in listOf(sink.north(3), sink.south(3))) {
            machine(motor, false)
            wire(box, motor)
        }
        power(true)
        note(box, "Two motors at 2 A each need 4 A. A third brings the current to 6 A, above the 5 A copper rating.", PonderPalette.RED)
        note(breaker, "For more load, run a separate protected feed from the transformer to another box.", PonderPalette.GREEN)
    }

    private fun equipment(name: String): Block = BuiltInRegistries.BLOCK.get(id(name))

    private fun program(machine: BlockPos, tier: Voltage, rate: Int) {
        world.modifyBlockEntityNBT(util.select().position(machine), BlockEntity::class.java, {
            it.putString("Voltage", tier.serializedName)
            it.putInt("Rate", rate)
            it.putInt("Amps", tier.ratedAmps.toInt())
            it.putString("Pattern", "constant")
            it.putString("Signal", "ignore")
        })
    }

    private fun programmable(contact: BlockPos, tier: Voltage, output: Boolean, rate: Int) {
        val side = if (output) Direction.WEST else Direction.EAST
        val machine = contact.relative(side)
        mount(machine, equipment(if (output) "programmable_source" else "programmable_load"))
        program(machine, tier, rate)
        val terminal = if (tier == Voltage.LV) Parts.TERMINAL.get() else equipment("terminal_${tier.serializedName}")
        place(contact, terminal, side, mode = if (output) TerminalMode.FROM_MACHINE else TerminalMode.TO_MACHINE)
    }

    private fun yard() {
        val terminal = source.above()
        place(terminal.below(2), Blocks.POLISHED_BLACKSTONE)
        place(terminal.below(), Parts.module("bushing"))
        place(terminal, equipment("terminal_hv"), Direction.WEST, mode = TerminalMode.FROM_MACHINE)
        note(terminal, "For an HV terminal, stack polished blackstone, a porcelain bushing and the terminal. Face the terminal towards the machine.")
        val breaker = middle.west(3).above()
        val knife = middle.above()
        val box = middle.east(3).above()
        for ((pos, centre, device) in listOf(Triple(breaker, "relay", "breaker_hv"),
            Triple(knife, "drive", "disconnect_hv"), Triple(box, "bus", "junction_box_hv"))) {
            for (z in -1..1) place(pos.offset(0, -2, z), Blocks.POLISHED_BLACKSTONE)
            for (z in listOf(-1, 1)) place(pos.offset(0, -1, z), Parts.module("bushing"))
            if (pos == breaker) note(pos.below(), "Build a row of three polished blackstone blocks along either horizontal axis. Place a bushing on each end.")
            place(pos.below(), Parts.module(centre))
            place(pos, equipment(device))
            if (pos == breaker) note(pos, "For a breaker, put the protection cabinet between the bushings. Mount the breaker on the cabinet.")
        }
        note(knife, "For a disconnect use a switch drive. For a junction box use busbars. The top block takes the wires.")
        val mast = sink.above()
        for (i in 1..2) place(mast.below(i), Parts.module("lattice"))
        for (z in listOf(-1, 1)) place(mast.offset(0, -1, z), Parts.module("bushing"))
        place(mast, Parts.TRAVERSE.get(), mast = 4)
        note(mast, "For a crossarm stack two lattice sections. Fit bushings on opposite sides of the upper section. Put the crossarm on top.")
        listOf(terminal, breaker, knife, box, mast).zipWithNext { a, b -> wire(a, b, Voltage.HV) }
        power(true, box)
        world.setBlock(knife.below(), Blocks.AIR.defaultBlockState(), false)
        power(false)
        note(knife.below(), "An incomplete unit cuts the circuit. Replace the missing part to restore the path without rewiring.", PonderPalette.RED)
        world.setBlock(knife.below(), Parts.module("drive").defaultBlockState(), false)
        power(true, knife)
    }

    private fun housing() {
        val top = middle.above()
        fun part(x: Int, y: Int, z: Int) = place(top.offset(x, y, z),
            dev.lineworks.power.block.IndustrialHousing.part(x, y, z))
        for (x in -1..1) for (z in -1..1) part(x, -2, z)
        note(top.below(2), "Build a 3 × 3 base of polished blackstone. Both transformer types require it.")
        part(0, -1, 0)
        for (x in listOf(-1, 1)) for (z in listOf(-1, 1)) part(x, -1, z)
        note(top.below(), "Place the winding in the centre and four oil radiators at the corners.")
        for (d in Direction.Plane.HORIZONTAL) part(d.stepX, -1, d.stepZ)
        place(top, Parts.TRANSFORMER_MV.get())
        note(top, "Fit four porcelain bushings between the radiators. Place the transformer on top in the centre.")
        mount(source, equipment("terminal_mv"))
        place(sink.below(), Blocks.POLISHED_BLACKSTONE)
        place(sink, Parts.module("bushing"))
        place(sink.above(), equipment("terminal_hv"))
        wire(source, top, Voltage.MV)
        wire(top, sink.above(), Voltage.HV)
        note(top, "Connect the different voltage spools directly to the top bushings. Removing a casing block stops conversion.")
        note(top, "Programmable MV and HV machines and LV machines above the LV rate also need this base. Connect a terminal to the controller.")
    }

    private fun testBench() {
        programmable(source, Voltage.MV, true, 2048)
        note(source.west(), "In Creative, a programmable source supplies FE. A programmable load consumes it. Use both to test a line.")
        click(source.west())
        note(source.west(), "Right-click the source. Pick MV, constant output and 2,048 FE/t. At 512 V this takes 5 A.")
        note(source.west(), "Set the current limit to 10 A and ignore redstone. The lower of the FE/t and current limits wins.")
        note(source, "Place an MV terminal on the FE face. Use the wrench until the amber arrow points towards the wire.")
        programmable(sink, Voltage.MV, false, 2048)
        click(sink.east())
        note(sink, "Set the load to MV and 2,048 FE/t. Point the blue terminal arrow into the load.")
        note(sink, "MV and HV terminals also work on other machines with FE ports. Match the terminal to the wire.")
        val breaker = middle.west(3)
        val knife = middle.west()
        val box = middle.east(2)
        mount(breaker, equipment("breaker_mv"))
        mount(knife, equipment("disconnect_mv"))
        mount(box, equipment("junction_box_mv"))
        note(breaker, "Keep every part at 512 V. Use an MV breaker, disconnect, junction box and insulated spool.")
        wire(source, breaker, Voltage.MV, true)
        wire(breaker, knife, Voltage.MV)
        wire(knife, box, Voltage.MV)
        wire(box, sink, Voltage.MV)
        power(true)
        note(box, "MV is rated for 4,096 FE/t at 10 A. The shared feed carries the sum of branch currents.")
        click(knife)
        world.cycleBlockProperty(knife, PowerNodeBlock.OPEN)
        power(false)
        note(knife, "Open the disconnect manually. The breaker responds to current and overload duration.")
        click(sink.east())
        note(sink.east(), "Try pulses for sudden changes, a ramp for a gradual increase, or random demand. Check the redstone setting.")
        click(knife)
        world.cycleBlockProperty(knife, PowerNodeBlock.OPEN)
        power(true)
        note(source, "Watch the current and temperature. A high source limit alone cannot force an idle machine to consume FE.", PonderPalette.GREEN)
    }

    private fun feeders() {
        programmable(source, Voltage.MV, true, 1000)
        note(source, "Two workshops need 400 FE/t each. Together they exceed the 512 FE/t rating of one LV wire.")
        val transformer = middle.west(2)
        mount(transformer, Parts.TRANSFORMER_LV.get())
        stepDown(transformer)
        note(transformer, "Step down near the workshops. This LV/MV transformer accepts up to 4,096 FE/t on its MV input.")
        wire(source, transformer, Voltage.MV, true)
        note(transformer, "The higher side sets conversion capacity in either direction. Each conversion consumes 1% of the input.")
        val first = middle.east().north(3)
        val second = middle.east().south(3)
        for (tap in listOf(first, second)) {
            mount(tap, Parts.BREAKER.get())
            wire(transformer, tap)
            val end = BlockPos(sink.x, sink.y, tap.z)
            programmable(end, Voltage.LV, false, 400)
            wire(tap, end)
        }
        note(first, "Run two copper lines directly from the transformer. Give each its own 5 A breaker.")
        note(second, "Splitting after a single copper wire would overload that wire. Check the entire path back to the transformer.", PonderPalette.RED)
        power(true, sink.north(3))
        note(transformer, "Set the source to 1,000 FE/t to cover losses. Each wire keeps its own rating.", PonderPalette.GREEN)
    }

    private fun overload() {
        val input = middle.west(3)
        val output = middle.east(3)
        mount(input, equipment("junction_box_hv"))
        for (start in listOf(source.north(3), source.south(3))) {
            programmable(start, Voltage.HV, true, 50000)
            wire(start, input, Voltage.HV)
        }
        note(source.north(3), "Set two HV sources to 50,000 FE/t each. Connect both terminals to one HV junction.")
        val breaker = middle.west()
        val knife = middle.east()
        mount(breaker, equipment("breaker_hv"))
        mount(knife, equipment("disconnect_hv"))
        mount(output, equipment("junction_box_hv"))
        wire(input, breaker, Voltage.HV, true)
        wire(breaker, knife, Voltage.HV)
        wire(knife, output, Voltage.HV)
        note(breaker, "Put the HV breaker and disconnect on the common line. A breaker on just one input would see only half the current.")
        for (end in listOf(sink.north(3), sink.south(3))) {
            programmable(end, Voltage.HV, false, 50000)
            wire(output, end, Voltage.HV)
        }
        note(output, "Set each HV load to 50,000 FE/t. Together they request 100,000 FE/t through one trunk.")
        note(knife, "At 2,048 V the rating is 65,536 FE/t or 40 A. The shared breaker carries about 61 A.")
        scene.addInstruction { p -> p.forEach(DemoLine::class.java) { it.running = true } }
        scene.overlay().showOutline(PonderPalette.RED, "overload", util.select().position(breaker), 90)
        scene.idle(90)
        world.cycleBlockProperty(breaker, PowerNodeBlock.OPEN)
        power(false)
        note(breaker, "61 A is about 153% of 40 A. The breaker trips after a delay. At five times the setting it trips immediately.", PonderPalette.RED)
        click(sink.north(3).east())
        click(sink.south(3).east())
        program(sink.north(3).east(), Voltage.HV, 25000)
        program(sink.south(3).east(), Voltage.HV, 25000)
        note(output, "Reduce both loads to 25,000 FE/t. The shared line now has room for losses.")
        click(breaker, wrench)
        world.cycleBlockProperty(breaker, PowerNodeBlock.OPEN)
        power(true, sink.north(3))
        note(breaker, "Reset the breaker. For 100,000 FE/t use two equal parallel lines with separate breakers or step up to EHV.", PonderPalette.GREEN)
        note(breaker, "The meter uses the wire rating. Yellow starts at 125%, a warning at 150% and sparks at 175%.")
        note(breaker, "At 200% sparks intensify. An unprotected wire can burn out at 120 °C. The breaker setting never changes the wire rating.")
    }

    private fun substation(high: Boolean) {
        val up = source.east(2)
        val down = sink.west(2)
        mount(up, Parts.TRANSFORMER_LV.get())
        mount(down, Parts.TRANSFORMER_LV.get(), facing = Direction.SOUTH)
        wire(source, up)
        if (high) note(up, "Start with copper. Raise 128 V to 512 V using an LV/MV transformer.")
        else {
            note(source, "At 128 V, sending 512 W takes 4 A. Long wires lose more power as heat.")
            note(up, "At 512 V the same power takes only 1 A. At equal resistance the loss falls by a factor of 16.")
            note(up, "Each conversion costs 1%. Use copper nearby. For a distant workshop, step up here.")
        }
        if (high) {
            val left = up.east()
            val right = down.west()
            mount(left, Parts.TRANSFORMER_MV.get(), 4)
            mount(right, Parts.TRANSFORMER_MV.get(), 2)
            note(left, "Link the transformers with an insulated spool. The MV/HV transformer raises 512 V to 2,048 V.")
            wire(up, left, Voltage.MV, true)
            note(right, "These motors have LV terminals. Never feed an LV terminal from an HV wire. Step down twice here.", PonderPalette.RED)
            note(down, "Use the wrench on both empty transformers. The first lowers 2,048 V to 512 V. The second restores 128 V.")
            note(right, "The MV/HV transformer converts up to 65,536 FE/t. One MV wire is rated for 4,096 FE/t.")
            stepDown(right)
            stepDown(down)
            val top = middle.above(3)
            mount(top, Parts.TRAVERSE.get(), 4)
            note(top, "Use a second transformer and a crossarm for high voltage. Each span reaches up to 128 blocks by default.")
            wire(left, top, Voltage.HV, true)
            wire(top, right, Voltage.HV)
            wire(right, down, Voltage.MV)
            scene.rotateCameraY(35f)
        } else {
            val post = middle.above(2)
            place(post.above(), Blocks.WAXED_CUT_COPPER)
            place(post, Parts.SUSPENSION.get())
            note(post, "Use an insulated spool to connect the 512 V sides. A suspension insulator supports the line between spans.")
            note(down, "The motor needs 128 V. Right-click the empty receiving transformer with a wrench so the arrow points down.")
            stepDown(down)
            wire(up, post, Voltage.MV, true)
            wire(post, down, Voltage.MV)
        }
        val box = down.east()
        mount(box, Parts.JUNCTION.get())
        wire(down, box)
        note(box, "Connect the 128 V output to the box with copper. Run a separate copper wire to each motor.")
        wire(box, sink)
        machine(sink.south(3), false)
        wire(box, sink.south(3))
        power(true)
        val transformers = if (high) listOf(up, up.east(), down.west(), down) else listOf(up, down)
        repeat(5) {
            transformers.forEach { pos ->
                world.modifyBlockEntity(pos, PowerNodeBlockEntity::class.java) { it.triggerEvent(42, 65) }
            }
            scene.idle(10)
        }
    }
}
