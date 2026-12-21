package dev.lineworks

import net.minecraft.core.registries.Registries
import net.minecraft.world.item.CreativeModeTab
import net.minecraft.network.chat.Component
import dev.lineworks.power.PowerRegistry
import dev.lineworks.power.item.SpoolItem
import net.minecraft.world.item.Item
import net.minecraft.world.item.ArmorItem
import net.minecraft.world.item.ArmorMaterial
import net.minecraft.world.item.Items
import net.minecraft.world.item.crafting.Ingredient
import net.minecraft.sounds.SoundEvents
import net.neoforged.neoforge.registries.DeferredRegister
import thedarkcolour.kotlinforforge.neoforge.forge.MOD_BUS
import java.util.function.Supplier

internal object ModItems {
    private val materials = DeferredRegister.create(Registries.ARMOR_MATERIAL, MOD_ID)
    private val items = DeferredRegister.create(Registries.ITEM, MOD_ID)
    private val defense = mapOf(
        ArmorItem.Type.HELMET to 2, ArmorItem.Type.CHESTPLATE to 5,
        ArmorItem.Type.LEGGINGS to 4, ArmorItem.Type.BOOTS to 2
    )
    private val electrician = materials.register("electrician", Supplier {
        ArmorMaterial(defense, 12, SoundEvents.ARMOR_EQUIP_LEATHER, { Ingredient.of(Items.LEATHER) },
            listOf(ArmorMaterial.Layer(id("electrician"))), 0f, 0f)
    })
    val suit = defense.keys.associateWith { type ->
        items.register("electrician_${type.name.lowercase()}", Supplier {
            ArmorItem(electrician, type, Item.Properties().durability(type.getDurability(18)))
        })
    }

    private val tabs = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MOD_ID)

    fun register() {
        tabs.register("main", Supplier {
            CreativeModeTab.builder()
                .title(Component.literal("Lineworks"))
                .icon { SpoolItem.filled(PowerRegistry.TRANSMISSION_SPOOL.get()) }
                .displayItems { _, output ->
                    with(PowerRegistry) {
                        blockItems().forEach { output.accept(it.get()) }
                        output.accept(CUTTERS.get())
                        output.accept(EMPTY_SPOOL.get())
                        listOf(COPPER_SPOOL, INSULATED_SPOOL, TRANSMISSION_SPOOL, EHV_SPOOL).forEach {
                            output.accept(SpoolItem.filled(it.get()))
                        }
                        listOf(COPPER_WIRE, INSULATED_WIRE, TRANSMISSION_WIRE, EHV_WIRE).forEach { output.accept(it.get()) }
                    }
                    suit.values.forEach { output.accept(it.get()) }
                }.build()
        })
        tabs.register(MOD_BUS)
        materials.register(MOD_BUS)
        items.register(MOD_BUS)
    }
}
