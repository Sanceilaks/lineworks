package dev.lineworks.power

import net.minecraft.core.component.DataComponentType
import net.minecraft.core.registries.Registries
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.CreativeModeTabs
import net.minecraft.world.item.Item
import net.minecraft.world.level.block.SoundType
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraft.world.level.block.state.BlockBehaviour
import net.minecraft.world.level.material.MapColor
import net.neoforged.neoforge.common.crafting.IngredientType
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent
import net.neoforged.neoforge.registries.DeferredHolder
import net.neoforged.neoforge.registries.DeferredRegister
import net.neoforged.neoforge.registries.NeoForgeRegistries
import dev.lineworks.MOD_ID
import dev.lineworks.power.block.PowerNodeBlock
import dev.lineworks.power.block.PowerNodeBlockEntity
import dev.lineworks.power.block.TerminalBlock
import dev.lineworks.power.block.TransformerBlock
import dev.lineworks.power.item.CuttersItem
import dev.lineworks.power.item.SpoolItem
import dev.lineworks.power.item.WireCoilItem
import thedarkcolour.kotlinforforge.neoforge.forge.MOD_BUS
import java.util.function.Supplier

/** Регистрация блоков, предметов и компонентов сети проводов. */
object PowerRegistry {
    private val blocks = DeferredRegister.create(Registries.BLOCK, MOD_ID)
    private val items = DeferredRegister.create(Registries.ITEM, MOD_ID)
    private val blockEntities = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MOD_ID)
    private val components = DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, MOD_ID)
    private val ingredients = DeferredRegister.create(NeoForgeRegistries.Keys.INGREDIENT_TYPES, MOD_ID)

    val WIRE_SPOOL: DeferredHolder<DataComponentType<*>, DataComponentType<WireSpool>> =
        components.registerComponentType("wire_spool") { builder ->
            builder.persistent(WireSpool.CODEC).networkSynchronized(WireSpool.STREAM_CODEC)
        }

    val FULL_SPOOL: DeferredHolder<IngredientType<*>, IngredientType<FullSpoolIngredient>> =
        ingredients.register("full_spool", Supplier {
            IngredientType(FullSpoolIngredient.CODEC)
        })

    private fun props() = BlockBehaviour.Properties.of()
        .mapColor(MapColor.METAL)
        .strength(1.5f)
        .sound(SoundType.COPPER)
        .noOcclusion()

    private val modules = listOf("bushing", "lattice", "radiator", "bus", "relay", "drive", "winding")
        .associateWith { key ->
            val block = blocks.register("hv_$key", Supplier { net.minecraft.world.level.block.Block(props()) })
            items.register("hv_$key", Supplier { BlockItem(block.get(), Item.Properties()) })
            block
        }

    fun module(name: String) = modules.getValue(name).get()

    val TERMINAL = blocks.register("terminal", Supplier<PowerNodeBlock> { TerminalBlock(props()) })
    val INSULATOR = blocks.register("insulator", Supplier { PowerNodeBlock(props(), NodeKind.INSULATOR, Voltage.LV) })
    val JUNCTION = blocks.register("junction_box", Supplier { PowerNodeBlock(props(), NodeKind.JUNCTION, Voltage.LV) })
    val STAND = blocks.register("terminal_stand", Supplier { PowerNodeBlock(props(), NodeKind.STAND, Voltage.LV) })
    val DISCONNECT = blocks.register("disconnect", Supplier { PowerNodeBlock(props(), NodeKind.DISCONNECT, Voltage.LV) })
    val BREAKER = blocks.register("breaker", Supplier { PowerNodeBlock(props(), NodeKind.BREAKER, Voltage.LV) })
    val SUSPENSION = blocks.register("suspension_insulator", Supplier { PowerNodeBlock(props(), NodeKind.SUSPENSION, Voltage.MV) })
    val TRAVERSE = blocks.register("traverse", Supplier { PowerNodeBlock(props(), NodeKind.TRAVERSE, Voltage.HV) })
    val TRANSFORMER_LV = blocks.register("transformer_lv", Supplier<PowerNodeBlock> { TransformerBlock(props(), Voltage.LV) })
    val TRANSFORMER_MV = blocks.register("transformer_mv", Supplier<PowerNodeBlock> { TransformerBlock(props(), Voltage.MV) })

    val TERMINAL_MV = blocks.register("terminal_mv", Supplier<PowerNodeBlock> { TerminalBlock(props(), Voltage.MV) })
    val JUNCTION_MV = blocks.register("junction_box_mv", Supplier<PowerNodeBlock> { PowerNodeBlock(props(), NodeKind.JUNCTION, Voltage.MV) })
    val DISCONNECT_MV = blocks.register("disconnect_mv", Supplier<PowerNodeBlock> { PowerNodeBlock(props(), NodeKind.DISCONNECT, Voltage.MV) })
    val BREAKER_MV = blocks.register("breaker_mv", Supplier<PowerNodeBlock> { PowerNodeBlock(props(), NodeKind.BREAKER, Voltage.MV) })
    val TERMINAL_HV = blocks.register("terminal_hv", Supplier<PowerNodeBlock> { TerminalBlock(props(), Voltage.HV) })
    val JUNCTION_HV = blocks.register("junction_box_hv", Supplier<PowerNodeBlock> { PowerNodeBlock(props(), NodeKind.JUNCTION, Voltage.HV) })
    val DISCONNECT_HV = blocks.register("disconnect_hv", Supplier<PowerNodeBlock> { PowerNodeBlock(props(), NodeKind.DISCONNECT, Voltage.HV) })
    val BREAKER_HV = blocks.register("breaker_hv", Supplier<PowerNodeBlock> { PowerNodeBlock(props(), NodeKind.BREAKER, Voltage.HV) })

    val STATION_INPUT_MV = blocks.register("station_input_mv", Supplier { PowerNodeBlock(props(), NodeKind.STATION_INPUT, Voltage.MV) })
    val STATION_INPUT_HV = blocks.register("station_input_hv", Supplier { PowerNodeBlock(props(), NodeKind.STATION_INPUT, Voltage.HV) })
    val STATION_OUTPUT_LV = blocks.register("station_output_lv", Supplier { PowerNodeBlock(props(), NodeKind.STATION_OUTPUT, Voltage.LV) })
    val STATION_OUTPUT_MV = blocks.register("station_output_mv", Supplier { PowerNodeBlock(props(), NodeKind.STATION_OUTPUT, Voltage.MV) })
    val STATION_OUTPUT_HV = blocks.register("station_output_hv", Supplier { PowerNodeBlock(props(), NodeKind.STATION_OUTPUT, Voltage.HV) })
    val FEEDER_LV = blocks.register("feeder_lv", Supplier { PowerNodeBlock(props(), NodeKind.BREAKER, Voltage.LV, feeder = true) })
    val FEEDER_MV = blocks.register("feeder_mv", Supplier { PowerNodeBlock(props(), NodeKind.BREAKER, Voltage.MV, feeder = true) })
    val FEEDER_HV = blocks.register("feeder_hv", Supplier { PowerNodeBlock(props(), NodeKind.BREAKER, Voltage.HV, feeder = true) })

    val TRAVERSE_EHV = blocks.register("traverse_ehv", Supplier { PowerNodeBlock(props(), NodeKind.TRAVERSE, Voltage.EHV) })
    val TRANSFORMER_HV = blocks.register("transformer_hv", Supplier<PowerNodeBlock> { TransformerBlock(props(), Voltage.HV) })
    val TERMINAL_EHV = blocks.register("terminal_ehv", Supplier<PowerNodeBlock> { TerminalBlock(props(), Voltage.EHV) })
    val JUNCTION_EHV = blocks.register("junction_box_ehv", Supplier<PowerNodeBlock> { PowerNodeBlock(props(), NodeKind.JUNCTION, Voltage.EHV) })
    val DISCONNECT_EHV = blocks.register("disconnect_ehv", Supplier<PowerNodeBlock> { PowerNodeBlock(props(), NodeKind.DISCONNECT, Voltage.EHV) })
    val BREAKER_EHV = blocks.register("breaker_ehv", Supplier<PowerNodeBlock> { PowerNodeBlock(props(), NodeKind.BREAKER, Voltage.EHV) })
    val STATION_INPUT_EHV = blocks.register("station_input_ehv", Supplier { PowerNodeBlock(props(), NodeKind.STATION_INPUT, Voltage.EHV) })
    val STATION_OUTPUT_EHV = blocks.register("station_output_ehv", Supplier { PowerNodeBlock(props(), NodeKind.STATION_OUTPUT, Voltage.EHV) })
    val FEEDER_EHV = blocks.register("feeder_ehv", Supplier { PowerNodeBlock(props(), NodeKind.BREAKER, Voltage.EHV, feeder = true) })

    private val industrialBlocks = listOf(
        TRANSFORMER_HV, TRAVERSE_EHV, TERMINAL_EHV, JUNCTION_EHV, DISCONNECT_EHV, BREAKER_EHV,
        STATION_INPUT_EHV, STATION_OUTPUT_EHV, FEEDER_EHV,
        STATION_INPUT_MV, STATION_INPUT_HV,
        STATION_OUTPUT_LV, STATION_OUTPUT_MV, STATION_OUTPUT_HV,
        FEEDER_LV, FEEDER_MV, FEEDER_HV,
        TERMINAL_MV, JUNCTION_MV, DISCONNECT_MV, BREAKER_MV,
        TERMINAL_HV, JUNCTION_HV, DISCONNECT_HV, BREAKER_HV
    )

    val NODE_BE: DeferredHolder<BlockEntityType<*>, BlockEntityType<PowerNodeBlockEntity>> =
        blockEntities.register("power_node", Supplier {
            BlockEntityType.Builder.of(
                ::PowerNodeBlockEntity,
                *industrialBlocks.map { it.get() }.toTypedArray(),
                TERMINAL.get(), INSULATOR.get(), JUNCTION.get(), STAND.get(), DISCONNECT.get(),
                BREAKER.get(), SUSPENSION.get(), TRAVERSE.get(), TRANSFORMER_LV.get(), TRANSFORMER_MV.get()
            ).build(null)
        })

    val EMPTY_SPOOL = items.register("empty_spool", Supplier { Item(Item.Properties().stacksTo(16)) })
    val COPPER_SPOOL = spool("copper_spool", Voltage.LV)
    val INSULATED_SPOOL = spool("insulated_spool", Voltage.MV)
    val TRANSMISSION_SPOOL = spool("transmission_spool", Voltage.HV)
    val EHV_SPOOL = spool("ehv_spool", Voltage.EHV)
    val COPPER_WIRE = coil("copper_wire", Voltage.LV)
    val INSULATED_WIRE = coil("insulated_wire", Voltage.MV)
    val TRANSMISSION_WIRE = coil("transmission_wire", Voltage.HV)
    val EHV_WIRE = coil("ehv_wire", Voltage.EHV)
    val CUTTERS = items.register("cutters", Supplier { CuttersItem(Item.Properties().stacksTo(1).durability(256)) })

    val TERMINAL_ITEM = blockItem("terminal", TERMINAL)
    val INSULATOR_ITEM = blockItem("insulator", INSULATOR)
    val JUNCTION_ITEM = blockItem("junction_box", JUNCTION)
    val STAND_ITEM = blockItem("terminal_stand", STAND)
    val DISCONNECT_ITEM = blockItem("disconnect", DISCONNECT)
    val BREAKER_ITEM = blockItem("breaker", BREAKER)
    val SUSPENSION_ITEM = blockItem("suspension_insulator", SUSPENSION)
    val TRAVERSE_ITEM = blockItem("traverse", TRAVERSE)
    val TRANSFORMER_LV_ITEM = blockItem("transformer_lv", TRANSFORMER_LV)
    val TRANSFORMER_MV_ITEM = blockItem("transformer_mv", TRANSFORMER_MV)

    private val industrialItems = industrialBlocks.map { blockItem(it.id.path, it) }

    private fun spool(name: String, voltage: Voltage) = items.register(name, Supplier {
        SpoolItem(Item.Properties().stacksTo(1).component(WIRE_SPOOL.get(), WireSpool(voltage, 0)), voltage)
    })

    private fun coil(name: String, voltage: Voltage) = items.register(name, Supplier {
        WireCoilItem(Item.Properties().stacksTo(16).component(WIRE_SPOOL.get(), WireSpool(voltage, 1)), voltage)
    })

    private fun blockItem(name: String, block: DeferredHolder<*, PowerNodeBlock>) =
        items.register(name, Supplier { BlockItem(block.get(), Item.Properties()) })

    fun register() {
        components.register(MOD_BUS)
        ingredients.register(MOD_BUS)
        blocks.register(MOD_BUS)
        items.register(MOD_BUS)
        blockEntities.register(MOD_BUS)
        MOD_BUS.addListener(::addCreative)
        MOD_BUS.addListener(PowerNodeBlockEntity::registerCapabilities)
    }

    private fun addCreative(event: BuildCreativeModeTabContentsEvent) {
        if (event.tabKey == CreativeModeTabs.FUNCTIONAL_BLOCKS) {
            modules.values.forEach { event.accept(it.get()) }
            industrialItems.forEach { event.accept(it.get()) }
            event.accept(TERMINAL_ITEM.get())
            event.accept(INSULATOR_ITEM.get())
            event.accept(JUNCTION_ITEM.get())
            event.accept(STAND_ITEM.get())
            event.accept(DISCONNECT_ITEM.get())
            event.accept(BREAKER_ITEM.get())
            event.accept(SUSPENSION_ITEM.get())
            event.accept(TRAVERSE_ITEM.get())
            event.accept(TRANSFORMER_LV_ITEM.get())
            event.accept(TRANSFORMER_MV_ITEM.get())
        }
        if (event.tabKey == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            event.accept(EMPTY_SPOOL.get())
            event.accept(SpoolItem.filled(COPPER_SPOOL.get()))
            event.accept(SpoolItem.filled(INSULATED_SPOOL.get()))
            event.accept(SpoolItem.filled(TRANSMISSION_SPOOL.get()))
            event.accept(SpoolItem.filled(EHV_SPOOL.get()))
            event.accept(CUTTERS.get())
        }
    }

    fun blockItems() = listOf(
        TERMINAL_ITEM, INSULATOR_ITEM, JUNCTION_ITEM, STAND_ITEM, DISCONNECT_ITEM,
        BREAKER_ITEM, SUSPENSION_ITEM, TRAVERSE_ITEM, TRANSFORMER_LV_ITEM, TRANSFORMER_MV_ITEM
    ) + industrialItems
}
