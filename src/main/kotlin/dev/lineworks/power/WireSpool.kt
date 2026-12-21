package dev.lineworks.power

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec

/** Остаток провода на катушке или в мотке. Метры целые, класс задаётся предметом. */
data class WireSpool(val voltage: Voltage, val meters: Int) {
    fun withMeters(value: Int) = copy(meters = value.coerceAtLeast(0))

    companion object {
        val CODEC: Codec<WireSpool> = RecordCodecBuilder.create { instance ->
            instance.group(
                Voltage.CODEC.fieldOf("voltage").forGetter(WireSpool::voltage),
                Codec.INT.fieldOf("meters").forGetter(WireSpool::meters)
            ).apply(instance, ::WireSpool)
        }
        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, WireSpool> = StreamCodec.composite(
            ByteBufCodecs.fromCodec(Voltage.CODEC), WireSpool::voltage,
            ByteBufCodecs.VAR_INT, WireSpool::meters,
            ::WireSpool
        )
    }
}
