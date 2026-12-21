package dev.lineworks.power.block


import com.mojang.serialization.MapCodec
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.ItemInteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.context.BlockPlaceContext
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.BaseEntityBlock
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.RenderShape
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.BlockEntityTicker
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.StateDefinition
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.BooleanProperty
import net.minecraft.world.level.block.state.properties.DirectionProperty
import net.minecraft.world.level.block.state.properties.EnumProperty
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape
import dev.lineworks.power.NodeKind
import dev.lineworks.power.PowerRegistry
import dev.lineworks.power.TerminalMode
import dev.lineworks.power.Voltage
import dev.lineworks.power.item.CuttersItem
import dev.lineworks.power.item.SpoolItem
import dev.lineworks.power.network.PowerNetwork

/** Крепление провода. Форма упрощена: модели блоков готовятся отдельно. */
open class PowerNodeBlock(
    properties: Properties,
    val kind: NodeKind,
    val voltage: Voltage,
    val feeder: Boolean = false
) : BaseEntityBlock(properties) {
    init {
        registerDefaultState(
            stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(OPEN, false)
                .setValue(POWERED, false)
                .setValue(MAST, 0)
        )
    }

    private val blockCodec: MapCodec<PowerNodeBlock> = MapCodec.unit(this)

    override fun codec(): MapCodec<out BaseEntityBlock> = blockCodec

    override fun getRenderShape(state: BlockState): RenderShape = RenderShape.MODEL

    override fun createBlockStateDefinition(builder: StateDefinition.Builder<Block, BlockState>) {
        builder.add(FACING, OPEN, POWERED)
        builder.add(MAST)
    }

    override fun getStateForPlacement(context: BlockPlaceContext): BlockState {
        val facing = if (kind == NodeKind.TERMINAL) context.clickedFace.opposite else context.horizontalDirection.opposite
        return defaultBlockState().setValue(FACING, facing)
    }

    override fun newBlockEntity(pos: BlockPos, state: BlockState): BlockEntity = PowerNodeBlockEntity(pos, state)

    override fun <T : BlockEntity> getTicker(level: Level, state: BlockState, type: BlockEntityType<T>): BlockEntityTicker<T>? {
        return if (!level.isClientSide && type == PowerRegistry.NODE_BE.get()) {
            BlockEntityTicker { lvl, pos, st, be -> (be as PowerNodeBlockEntity).serverTick(lvl, pos, st) }
        } else null
    }

    override fun getShape(state: BlockState, level: BlockGetter, pos: BlockPos, context: CollisionContext): VoxelShape {
        return if (kind == NodeKind.TERMINAL || kind == NodeKind.INSULATOR || kind == NodeKind.STAND) SMALL else Shapes.block()
    }

    override fun useItemOn(
        stack: ItemStack, state: BlockState, level: Level, pos: BlockPos,
        player: Player, hand: InteractionHand, hit: BlockHitResult
    ): ItemInteractionResult {
        if (stack.isEmpty) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION
        if (level.isClientSide) return ItemInteractionResult.SUCCESS
        val server = level as ServerLevel
        if (stack.item is SpoolItem) {
            return PowerNetwork.useSpool(server, player, hand, pos, hit)
        }
        if (stack.item is CuttersItem) {
            return PowerNetwork.useCutters(server, player, pos, hit.location)
        }
        if (isWrench(stack)) {
            PowerNetwork.useWrench(server, player, pos)
            return ItemInteractionResult.SUCCESS
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION
    }

    override fun useWithoutItem(
        state: BlockState, level: Level, pos: BlockPos, player: Player, hit: BlockHitResult
    ): InteractionResult {
        if (player.isShiftKeyDown && player.mainHandItem.isEmpty) {
            if (level.isClientSide) dev.lineworks.power.net.Meter.open(pos)
            return InteractionResult.sidedSuccess(level.isClientSide)
        }
        if (level.isClientSide) return InteractionResult.SUCCESS
        if (kind == NodeKind.DISCONNECT || kind == NodeKind.BREAKER) {
            PowerNetwork.toggleSwitch(level as ServerLevel, player, pos)
            return InteractionResult.SUCCESS
        }
        return InteractionResult.PASS
    }

    override fun neighborChanged(state: BlockState, level: Level, pos: BlockPos, block: Block, fromPos: BlockPos, moving: Boolean) {
        if (!level.isClientSide && (kind == NodeKind.DISCONNECT || kind == NodeKind.BREAKER)) {
            PowerNetwork.readRedstone(level as ServerLevel, pos)
        }
        if (!level.isClientSide && kind == NodeKind.TERMINAL) {
            (level.getBlockEntity(pos) as? PowerNodeBlockEntity)?.invalidateContact()
        }
    }

    override fun onRemove(state: BlockState, level: Level, pos: BlockPos, newState: BlockState, moving: Boolean) {
        if (!state.`is`(newState.block) && level is ServerLevel) {
            PowerNetwork.destroyNode(level, pos)
        }
        super.onRemove(state, level, pos, newState, moving)
    }

    override fun getPistonPushReaction(state: BlockState) = net.minecraft.world.level.material.PushReaction.BLOCK

    override fun hasAnalogOutputSignal(state: BlockState) = kind == NodeKind.BREAKER

    override fun getAnalogOutputSignal(state: BlockState, level: Level, pos: BlockPos): Int {
        val node = if (level is ServerLevel) PowerNetwork.data(level).nodeAt(pos) else null
        return if (node?.tripped == true) 15 else 0
    }

    companion object {
        val MODE: EnumProperty<TerminalMode> = EnumProperty.create("mode", TerminalMode::class.java)
        // true — трансформатор повышает напряжение, false — понижает. Совпадает с PowerNode.stepUp.
        val STEP_UP: BooleanProperty = BooleanProperty.create("step_up")
        val FACING: DirectionProperty = BlockStateProperties.FACING
        // 0 — без магистрали, 1–4 — направление выхода по порядку горизонтальных граней.
        val MAST = net.minecraft.world.level.block.state.properties.IntegerProperty.create("mast", 0, 4)
        val OPEN: BooleanProperty = BooleanProperty.create("open")
        val POWERED: BooleanProperty = BlockStateProperties.POWERED
        private val SMALL: VoxelShape = Block.box(3.0, 3.0, 3.0, 13.0, 13.0, 13.0)

        fun isWrench(stack: ItemStack): Boolean {
            val key = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.item)
            if (key.toString() == "create:wrench") return true
            return stack.`is`(net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.ITEM, net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("c", "tools/wrench")))
        }
    }
}

/** Minecraft собирает свойства до инициализации kind, поэтому режим объявлен только в классе клеммы. */
class TerminalBlock(properties: Properties, voltage: Voltage = Voltage.LV) : PowerNodeBlock(properties, NodeKind.TERMINAL, voltage) {
    init {
        registerDefaultState(defaultBlockState().setValue(MODE, TerminalMode.OFF))
    }

    override fun createBlockStateDefinition(builder: StateDefinition.Builder<Block, BlockState>) {
        super.createBlockStateDefinition(builder)
        builder.add(MODE)
    }
}

/**
 * Minecraft собирает свойства до инициализации kind, поэтому направление
 * объявлено только в классе трансформатора. По умолчанию блок повышает напряжение.
 */
class TransformerBlock(properties: Properties, voltage: Voltage) : PowerNodeBlock(properties, NodeKind.TRANSFORMER, voltage) {
    init {
        registerDefaultState(defaultBlockState().setValue(STEP_UP, true))
    }

    override fun createBlockStateDefinition(builder: StateDefinition.Builder<Block, BlockState>) {
        super.createBlockStateDefinition(builder)
        builder.add(STEP_UP)
    }
}
