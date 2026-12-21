package dev.lineworks.power

import com.mojang.serialization.MapCodec
import com.mojang.serialization.codecs.RecordCodecBuilder
import net.minecraft.world.item.ItemStack
import net.neoforged.neoforge.common.crafting.ICustomIngredient
import net.neoforged.neoforge.common.crafting.IngredientType
import java.util.stream.Stream

/** В рецепт улучшения принимается только полная катушка указанного класса. */
class FullSpoolIngredient(val voltage: Voltage) : ICustomIngredient {
    override fun test(stack: ItemStack): Boolean {
        val spool = stack.get(PowerRegistry.WIRE_SPOOL.get()) ?: return false
        return spool.voltage == voltage && spool.meters >= voltage.maxSpan() && stack.item is dev.lineworks.power.item.SpoolItem
    }

    override fun getItems(): Stream<ItemStack> {
        val item = when (voltage) {
            Voltage.LV -> PowerRegistry.COPPER_SPOOL.get()
            Voltage.MV -> PowerRegistry.INSULATED_SPOOL.get()
            Voltage.HV -> PowerRegistry.TRANSMISSION_SPOOL.get()
            Voltage.EHV -> PowerRegistry.EHV_SPOOL.get()
        }
        return Stream.of(dev.lineworks.power.item.SpoolItem.filled(item))
    }

    override fun isSimple(): Boolean = false

    override fun getType(): IngredientType<*> = PowerRegistry.FULL_SPOOL.get()

    override fun equals(other: Any?): Boolean = other is FullSpoolIngredient && other.voltage == voltage
    override fun hashCode(): Int = voltage.hashCode()

    companion object {
        val CODEC: MapCodec<FullSpoolIngredient> = RecordCodecBuilder.mapCodec { instance ->
            instance.group(Voltage.CODEC.fieldOf("voltage").forGetter(FullSpoolIngredient::voltage))
                .apply(instance, ::FullSpoolIngredient)
        }
    }
}
