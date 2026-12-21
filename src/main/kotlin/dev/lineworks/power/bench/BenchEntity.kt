package dev.lineworks.power.bench

import net.minecraft.core.BlockPos
import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.neoforged.neoforge.energy.IEnergyStorage
import dev.lineworks.power.block.IndustrialHousing
import dev.lineworks.power.PowerConfig
import dev.lineworks.power.Voltage

enum class Pattern { CONSTANT, PULSE, RANDOM, RAMP }
enum class Signal { IGNORE, HIGH, LOW }

data class BenchSettings(
    val voltage: Voltage = Voltage.LV,
    val rate: Int = Voltage.LV.rate(),
    val amps: Int = Voltage.LV.ratedAmps.toInt(),
    val pattern: Pattern = Pattern.CONSTANT,
    val signal: Signal = Signal.IGNORE
) {
    fun valid() = rate in 0..1_000_000 && amps in 0..100_000

    fun budget(time: Long, powered: Boolean, watts: Double, seed: Long): Int {
        if ((signal == Signal.HIGH && !powered) || (signal == Signal.LOW && powered)) return 0
        val peak = minOf(rate, (voltage.volts * amps / watts).toInt())
        return when (pattern) {
            Pattern.CONSTANT -> peak
            Pattern.PULSE -> if (time % (PowerConfig.pulseOnTicks + PowerConfig.pulseOffTicks) < PowerConfig.pulseOnTicks) peak else 0
            Pattern.RANDOM -> kotlin.random.Random(time / PowerConfig.randomTicks xor seed).nextInt(peak + 1)
            Pattern.RAMP -> (peak * (time % PowerConfig.rampTicks) / (PowerConfig.rampTicks - 1)).toInt()
        }
    }
}

/** Все шесть граней делят один бюджет. Симуляции расход не увеличивают. */
class BenchEntity(pos: BlockPos, state: BlockState) :
    BlockEntity(BenchRegistry.ENTITY.get(), pos, state), IEnergyStorage {
    private val housing = IndustrialHousing()
    private var incomplete = false
    private val source = (state.block as BenchBlock).source
    var settings = BenchSettings()
        private set
    val voltage get() = settings.voltage
    private var tick = Long.MIN_VALUE
    private var used = 0
    private var previous = 0
    private var total = 0L
    private var limit = 0
    private var previousLimit = 0

    fun configure(next: BenchSettings) {
        if (!next.valid() || next == settings) return
        val changedVoltage = next.voltage != voltage
        settings = next
        // Новый лимит вступит в силу на следующем тике. Уже выданные FE не возвращаем.
        if (changedVoltage) level?.invalidateCapabilities(blockPos)
        setChanged()
    }

    private fun begin() {
        val world = level ?: return
        val now = world.gameTime
        if (now == tick) return
        val powered = settings.signal != Signal.IGNORE && world.hasNeighborSignal(blockPos)
        val watts = PowerConfig.wattsPerTickFE()
        previous = if (now == tick + 1) used else 0
        previousLimit = if (now == tick + 1) limit
        else settings.budget((now - 1).coerceAtLeast(0), powered, watts, blockPos.asLong())
        used = 0
        tick = now
        incomplete = (voltage != Voltage.LV || settings.rate > Voltage.LV.rate()) && !housing.ready(world, blockPos)
        limit = if (incomplete) 0 else settings.budget(now, powered, watts, blockPos.asLong())
    }

    fun snapshot(): BenchInfo {
        begin()
        return BenchInfo(blockPos, settings, previousLimit, previous, total, incomplete)
    }

    private fun exchange(request: Int, simulate: Boolean): Int {
        if (isRemoved || level?.isClientSide != false || request <= 0) return 0
        begin()
        val accepted = minOf(request, limit - used)
        if (!simulate && accepted > 0) {
            used += accepted
            total += accepted
            setChanged()
        }
        return accepted
    }

    override fun canExtract() = source
    override fun canReceive() = !source
    override fun extractEnergy(toExtract: Int, simulate: Boolean) = if (source) exchange(toExtract, simulate) else 0
    override fun receiveEnergy(toReceive: Int, simulate: Boolean) = if (source) 0 else exchange(toReceive, simulate)
    override fun getMaxEnergyStored() = settings.rate
    override fun getEnergyStored() = if (source) exchange(Int.MAX_VALUE, true) else 0

    override fun saveAdditional(tag: CompoundTag, registries: HolderLookup.Provider) {
        super.saveAdditional(tag, registries)
        tag.putString("Voltage", voltage.serializedName)
        tag.putInt("Rate", settings.rate)
        tag.putInt("Amps", settings.amps)
        tag.putString("Pattern", settings.pattern.name.lowercase())
        tag.putString("Signal", settings.signal.name.lowercase())
        tag.putLong("TotalFE", total)
    }

    override fun loadAdditional(tag: CompoundTag, registries: HolderLookup.Provider) {
        super.loadAdditional(tag, registries)
        val tier = Voltage.entries.firstOrNull { it.serializedName == tag.getString("Voltage") } ?: Voltage.LV
        settings = BenchSettings(
            tier,
            if (tag.contains("Rate")) tag.getInt("Rate").coerceIn(0, 1_000_000) else tier.rate(),
            if (tag.contains("Amps")) tag.getInt("Amps").coerceIn(0, 100_000) else tier.ratedAmps.toInt(),
            Pattern.entries.firstOrNull { it.name.equals(tag.getString("Pattern"), true) } ?: Pattern.CONSTANT,
            Signal.entries.firstOrNull { it.name.equals(tag.getString("Signal"), true) } ?: Signal.IGNORE
        )
        total = tag.getLong("TotalFE").coerceAtLeast(0)
    }
}
