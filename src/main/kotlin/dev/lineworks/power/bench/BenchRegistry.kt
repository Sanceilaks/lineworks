package dev.lineworks.power.bench

import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.CreativeModeTabs
import net.minecraft.world.item.Item
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.EntityBlock
import net.minecraft.world.level.block.SoundType
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraft.world.level.block.state.BlockBehaviour
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.BlockHitResult
import net.neoforged.neoforge.capabilities.Capabilities
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent
import net.neoforged.neoforge.registries.DeferredHolder
import net.neoforged.neoforge.registries.DeferredRegister
import dev.lineworks.MOD_ID
import thedarkcolour.kotlinforforge.neoforge.forge.MOD_BUS
import java.util.function.Supplier

object BenchRegistry {
    private val blocks = DeferredRegister.create(Registries.BLOCK, MOD_ID)
    private val items = DeferredRegister.create(Registries.ITEM, MOD_ID)
    private val entities = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MOD_ID)

    val SOURCE = blocks.register("programmable_source", Supplier { BenchBlock(true) })
    val LOAD = blocks.register("programmable_load", Supplier { BenchBlock(false) })
    val ENTITY: DeferredHolder<BlockEntityType<*>, BlockEntityType<BenchEntity>> =
        entities.register("bench", Supplier {
            BlockEntityType.Builder.of(::BenchEntity, SOURCE.get(), LOAD.get()).build(null)
        })

    fun register() {
        for (block in listOf(SOURCE, LOAD)) {
            items.register(block.id.path, Supplier { BlockItem(block.get(), Item.Properties()) })
        }
        blocks.register(MOD_BUS)
        items.register(MOD_BUS)
        entities.register(MOD_BUS)
        MOD_BUS.addListener(BenchPackets::register)
        MOD_BUS.addListener(::capabilities)
        MOD_BUS.addListener(::creative)
    }

    private fun creative(event: BuildCreativeModeTabContentsEvent) {
        if (event.tabKey == CreativeModeTabs.FUNCTIONAL_BLOCKS) {
            event.accept(SOURCE.get())
            event.accept(LOAD.get())
        }
    }

    private fun capabilities(event: RegisterCapabilitiesEvent) {
        event.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, ENTITY.get()) { be, _ -> be }
    }
}

class BenchBlock(val source: Boolean) :
    Block(BlockBehaviour.Properties.of().strength(3f).sound(SoundType.METAL).noOcclusion().lightLevel { 6 }), EntityBlock {
    override fun newBlockEntity(pos: BlockPos, state: BlockState) = BenchEntity(pos, state)

    override fun useWithoutItem(
        state: BlockState, level: Level, pos: BlockPos, player: Player, hit: BlockHitResult
    ): InteractionResult {
        if (level.isClientSide) {
            if (player.isShiftKeyDown && player.mainHandItem.isEmpty) dev.lineworks.power.net.Meter.open(pos)
            else BenchPackets.open(pos, source)
        }
        return InteractionResult.sidedSuccess(level.isClientSide)
    }
}
