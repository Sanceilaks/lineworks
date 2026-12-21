package dev.lineworks.power.item

import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResultHolder
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.level.Level
import net.minecraft.core.BlockPos
import dev.lineworks.power.PowerConfig
import dev.lineworks.power.PowerRegistry
import dev.lineworks.power.Voltage
import dev.lineworks.power.WireSpool
import dev.lineworks.power.network.PowerNetwork

class SpoolItem(properties: Properties, val voltage: Voltage) : Item(properties) {
    override fun hasCraftingRemainingItem(stack: ItemStack) = true

    override fun getCraftingRemainingItem(stack: ItemStack): ItemStack = ItemStack(PowerRegistry.EMPTY_SPOOL.get())

    override fun appendHoverText(stack: ItemStack, context: TooltipContext, tooltip: MutableList<Component>, flag: TooltipFlag) {
        val meters = meters(stack)
        tooltip += Component.translatable("item.lineworks.spool.meters", meters, voltage.maxSpan())
        tooltip += Component.translatable("voltage.lineworks.${voltage.serializedName}")
    }

    override fun isBarVisible(stack: ItemStack) = true
    override fun getBarWidth(stack: ItemStack): Int {
        val capacity = voltage.maxSpan().coerceAtLeast(1)
        return (13 * meters(stack) / capacity).coerceIn(0, 13)
    }

    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResultHolder<ItemStack> {
        val stack = player.getItemInHand(hand)
        if (player.isShiftKeyDown) {
            if (!level.isClientSide) PowerNetwork.cancelSelect(player)
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide)
        }
        return InteractionResultHolder.pass(stack)
    }

    companion object {
        fun meters(stack: ItemStack): Int = stack.get(PowerRegistry.WIRE_SPOOL.get())?.meters ?: 0

        fun setMeters(stack: ItemStack, meters: Int) {
            val current = stack.get(PowerRegistry.WIRE_SPOOL.get())
            val voltage = (stack.item as? SpoolItem)?.voltage ?: current?.voltage ?: return
            stack.set(PowerRegistry.WIRE_SPOOL.get(), WireSpool(voltage, meters.coerceAtLeast(0)))
        }

        fun filled(item: Item): ItemStack {
            val stack = ItemStack(item)
            val voltage = (item as SpoolItem).voltage
            stack.set(PowerRegistry.WIRE_SPOOL.get(), WireSpool(voltage, PowerConfig.spoolCapacity(voltage)))
            return stack
        }
    }
}

class WireCoilItem(properties: Properties, val voltage: Voltage) : Item(properties) {
    override fun appendHoverText(stack: ItemStack, context: TooltipContext, tooltip: MutableList<Component>, flag: TooltipFlag) {
        tooltip += Component.translatable("item.lineworks.spool.meters", stack.get(PowerRegistry.WIRE_SPOOL.get())?.meters ?: 1, voltage.maxSpan())
    }
}

class CuttersItem(properties: Properties) : Item(properties)
