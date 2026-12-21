package dev.lineworks

import net.minecraft.resources.ResourceLocation
import net.neoforged.fml.common.Mod
import dev.lineworks.power.PowerLines

const val MOD_ID = "lineworks"
fun id(path: String) = ResourceLocation.fromNamespaceAndPath(MOD_ID, path)

@Mod(MOD_ID)
object Lineworks {
    init {
        ModItems.register()
        PowerLines.register()
    }
}
