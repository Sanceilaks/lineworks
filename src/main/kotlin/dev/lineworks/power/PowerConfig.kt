package dev.lineworks.power

import net.neoforged.neoforge.common.ModConfigSpec

/** Серверные лимиты сети. Изменение длины действует только на новые пролёты. */
object PowerConfig {
    private val builder = ModConfigSpec.Builder()

    private val lvSpan = builder.defineInRange("span.lv", 32, 1, 512)
    private val mvSpan = builder.defineInRange("span.mv", 64, 1, 512)
    private val hvSpan = builder.defineInRange("span.hv", 128, 1, 512)
    private val ehvSpan = builder.defineInRange("span.ehv", 256, 1, 512)
    private val lvRate = builder.defineInRange("rate.lv", Voltage.LV.defaultRate, 1, 1_000_000)
    private val mvRate = builder.defineInRange("rate.mv", Voltage.MV.defaultRate, 1, 1_000_000)
    private val hvRate = builder.defineInRange("rate.hv", Voltage.HV.defaultRate, 1, 1_000_000)
    private val ehvRate = builder.defineInRange("rate.ehv", Voltage.EHV.defaultRate, 1, 1_000_000)
    // A span caches resistance and cooling for its lifetime.
    private val volts = Voltage.entries.map {
        builder.comment("Line voltage in V. Keep LV < MV < HV < EHV.")
            .worldRestart().defineInRange("volts.${it.serializedName}", it.defaultVolts, 1.0, 65_536.0)
    }
    private val amps = Voltage.entries.map {
        builder.comment("Rated current in A for heating and protection. Overload is allowed.")
            .worldRestart().defineInRange("ratedAmps.${it.serializedName}", it.defaultAmps.toInt(), 1, 1_000)
    }
    private val losses = Voltage.entries.map {
        builder.comment("Percent lost over 100 blocks at rated current. Use 4.0 for 4%.")
            .worldRestart().defineInRange("lossPercentPer100Blocks.${it.serializedName}", it.defaultLossPercent, 0.001, 100.0)
    }
    private val joules = builder.defineInRange("physics.joulesPerFE", 0.0625, 0.001, 100.0)
    private val ambient = builder.defineInRange("physics.ambientCelsius", 20.0, -50.0, 60.0)
    private val lvCapacity = builder.defineInRange("capacity.lv", 32, 1, 512)
    private val mvCapacity = builder.defineInRange("capacity.mv", 64, 1, 512)
    private val hvCapacity = builder.defineInRange("capacity.hv", 128, 1, 512)
    private val ehvCapacity = builder.defineInRange("capacity.ehv", 256, 1, 512)
    private val breaker = builder.define("protection.breaker", true)
    private val explosions = builder.define("protection.explosions", true)
    private val budget = builder.defineInRange("physics.budgetMicros", 2_000, 50, 50_000)

    // Standalone circuit checks run without a world or a loaded server config.
    private operator fun <T> ModConfigSpec.ConfigValue<T>.getValue(owner: PowerConfig, property: kotlin.reflect.KProperty<*>): T =
        if (SPEC.isLoaded) get() else getDefault()

    // thermal
    val ratedRiseCelsius by builder.comment("Steady temperature rise above ambient at rated current, in degrees C.")
        .worldRestart().defineInRange("thermal.ratedRiseCelsius", 40.0, 0.01, 1000.0)
    val thermalTicks by builder.comment("Ticks to reach 63% of a temperature change. 20 ticks = 1 second.")
        .worldRestart().defineInRange("thermal.thermalTicks", 200, 1, 72000)
    val failureCelsius by builder.comment("Failure threshold under overload. Set above ambient plus rated rise.")
        .worldRestart().defineInRange("thermal.failureCelsius", 120.0, 1.0, 5000.0)

    // breaker
    val tripRatio by builder.comment("Sustained current divided by breaker setting. Higher ratios trip sooner.")
        .worldRestart().defineInRange("breaker.tripRatio", 1.35, 1.001, 100.0)
    val instantRatio by builder.comment("Current multiple for an instant trip. Keep above tripRatio.")
        .worldRestart().defineInRange("breaker.instantRatio", 5.0, 1.001, 1000.0)
    val breakerTicks by builder.comment("Time constant for breaker heating and cooling in ticks.")
        .worldRestart().defineInRange("breaker.breakerTicks", 130, 1, 72000)
    val backupDelayTicks by builder.comment("Extra ticks before an upstream feeder trips.")
        .worldRestart().defineInRange("breaker.backupDelayTicks", 8, 0, 1200)

    // alerts
    val cautionRatio by builder.comment("Current / rating. Keep caution <= warning <= spark <= emergency.")
        .worldRestart().defineInRange("alerts.cautionRatio", 1.25, 1.0, 100.0)
    val warningRatio by builder.worldRestart().defineInRange("alerts.warningRatio", 1.5, 1.0, 100.0)
    val sparkRatio by builder.worldRestart().defineInRange("alerts.sparkRatio", 1.75, 1.0, 100.0)
    val emergencyRatio by builder.worldRestart().defineInRange("alerts.emergencyRatio", 2.0, 1.0, 100.0)
    val warningDelayTicks by builder.comment("Consecutive ticks above the warning threshold before alerts.")
        .worldRestart().defineInRange("alerts.warningDelayTicks", 6, 1, 1200)
    val warningRadius by builder.comment("Warning range in blocks around the wire endpoint.")
        .worldRestart().defineInRange("alerts.warningRadius", 12, 0, 128)
    val warningCooldownTicks by builder.worldRestart().defineInRange("alerts.warningCooldownTicks", 100, 0, 72000)
    val sparkIntervalTicks by builder.worldRestart().defineInRange("alerts.sparkIntervalTicks", 20, 1, 1200)
    val emergencyIntervalTicks by builder.worldRestart().defineInRange("alerts.emergencyIntervalTicks", 5, 1, 1200)
    val sparkCount by builder.worldRestart().defineInRange("alerts.sparkCount", 4, 1, 64)
    val showWarnings by builder.worldRestart().define("alerts.showWarnings", true)
    val playWarnings by builder.worldRestart().define("alerts.playWarnings", true)
    val showSparks by builder.worldRestart().define("alerts.showSparks", true)
    val playSparks by builder.worldRestart().define("alerts.playSparks", true)

    // protection
    val explosionStrength by builder.worldRestart().defineInRange("protection.explosionStrength", 1.5, 0.0, 16.0)
    val flashParticles by builder.worldRestart().defineInRange("protection.flashParticles", 48, 1, 256)

    // equipment
    val conversionLossPercent by builder.comment("Whole percent lost at each transformer or voltage-changing substation.")
        .worldRestart().defineInRange("equipment.conversionLossPercent", 1, 0, 99)
    val bufferTicks by builder.comment("Terminal and transformer storage in ticks of the configured FE/t rate.")
        .worldRestart().defineInRange("equipment.bufferTicks", 4, 1, 128)
    val refillDivisor by builder.comment("Reserve refill per tick = tier rate divided by this value.")
        .worldRestart().defineInRange("equipment.refillDivisor", 16, 1, 10000)
    val motorStartTicks by builder.comment("Ticks of running demand requested during startup.")
        .worldRestart().defineInRange("equipment.motorStartTicks", 4, 1, 128)
    val motorReserveTicks by builder.comment("Use startup demand while stored FE covers at most this many ticks.")
        .worldRestart().defineInRange("equipment.motorReserveTicks", 2, 0, 128)
    val idleNotifyTicks by builder.worldRestart().defineInRange("equipment.idleNotifyTicks", 40, 1, 72000)
    val selectionSeconds by builder.comment("Time in seconds to finish connecting a wire.")
        .worldRestart().defineInRange("equipment.selectionSeconds", 120, 1, 3600)

    // station
    val storageTicks by builder.comment("Storage in ticks of rated input. Keep burstTicks below storageTicks.")
        .worldRestart().defineInRange("station.storageTicks", 40, 1, 500)
    val burstTicks by builder.comment("Maximum output per tick as a multiple of input rate.")
        .worldRestart().defineInRange("station.burstTicks", 4, 1, 128)
    val sampleTicks by builder.comment("Ticks per window for averaging substation demand.")
        .worldRestart().defineInRange("station.sampleTicks", 20, 1, 1200)
    val rampDivisor by builder.comment("Maximum increase per window = rate divided by this value.")
        .worldRestart().defineInRange("station.rampDivisor", 8, 1, 10000)
    val maxLossCompensation by builder.comment("Maximum extra input as a percent of demand for wire losses. Zero disables compensation.")
        .worldRestart().defineInRange("station.maxLossCompensationPercent", 100, 0, 500)
    val relativeDeadband by builder.comment("Ignore small changes within this percent of the current order, capped by rate / deadbandDivisor.")
        .worldRestart().defineInRange("station.relativeDeadbandPercent", 0.5, 0.0, 100.0)
    val deadbandDivisor by builder.comment("Maximum deadband is the input rate divided by this value.")
        .worldRestart().defineInRange("station.deadbandDivisor", 32, 1, 10000)
    val targetPercent by builder.comment("Buffer fill target. Set lowPercent < targetPercent < highPercent.")
        .worldRestart().defineInRange("station.targetPercent", 50, 1, 99)
    val lowPercent by builder.worldRestart().defineInRange("station.lowPercent", 30, 0, 99)
    val highPercent by builder.worldRestart().defineInRange("station.highPercent", 80, 1, 100)
    val correctionTicks by builder.comment("Spread the buffer deficit or surplus over this many ticks.")
        .worldRestart().defineInRange("station.correctionTicks", 80, 1, 72000)
    val confirmationWindows by builder.comment("Consecutive matching windows before changing the order.")
        .worldRestart().defineInRange("station.confirmationWindows", 3, 1, 100)

    // bench
    val pulseOnTicks by builder.comment("Bench pulse, random and ramp durations use game ticks.")
        .worldRestart().defineInRange("bench.pulseOnTicks", 20, 1, 72000)
    val pulseOffTicks by builder.worldRestart().defineInRange("bench.pulseOffTicks", 20, 1, 72000)
    val randomTicks by builder.worldRestart().defineInRange("bench.randomTicks", 20, 1, 72000)
    val rampTicks by builder.worldRestart().defineInRange("bench.rampTicks", 200, 2, 72000)

    val maxTracked by builder.comment("Maximum number of tracked blocks per player. History stays on the client.")
        .worldRestart().defineInRange("meter.maxTracked", 4, 1, 32)
    val historyPoints by builder.worldRestart().defineInRange("meter.historyPoints", 80, 2, 1024)
    val trackingTicks by builder.comment("Server sampling interval per tracked block. Short intervals increase traffic.")
        .worldRestart().defineInRange("meter.trackingTicks", 20, 1, 1200)
    val panelTicks by builder.comment("Polling interval while the meter screen is open.")
        .worldRestart().defineInRange("meter.panelTicks", 5, 3, 200)
    val firstRetryTicks by builder.comment("Delays in ticks after a machine connection fails. The last delay repeats.")
        .worldRestart().defineInRange("machine.firstRetryTicks", 1, 1, 1200)
    val secondRetryTicks by builder.worldRestart().defineInRange("machine.secondRetryTicks", 5, 1, 1200)
    val thirdRetryTicks by builder.worldRestart().defineInRange("machine.thirdRetryTicks", 20, 1, 1200)
    val repeatRetryTicks by builder.worldRestart().defineInRange("machine.repeatRetryTicks", 40, 1, 1200)

    val efficiencyPercent get() = 100 - conversionLossPercent

    val SPEC: ModConfigSpec = builder.build()

    fun spanLimit(voltage: Voltage) = when (voltage) {
        Voltage.LV -> lvSpan.get()
        Voltage.MV -> mvSpan.get()
        Voltage.HV -> hvSpan.get()
        Voltage.EHV -> ehvSpan.get()
    }

    fun rateLimit(voltage: Voltage) = if (!SPEC.isLoaded) voltage.defaultRate else when (voltage) {
        Voltage.LV -> lvRate.get()
        Voltage.MV -> mvRate.get()
        Voltage.HV -> hvRate.get()
        Voltage.EHV -> ehvRate.get()
    }

    fun volts(tier: Voltage) = if (SPEC.isLoaded) volts[tier.ordinal].get() else tier.defaultVolts
    fun ratedAmps(tier: Voltage) = if (SPEC.isLoaded) amps[tier.ordinal].get().toDouble() else tier.defaultAmps
    fun lossPercent(tier: Voltage) = if (SPEC.isLoaded) losses[tier.ordinal].get() else tier.defaultLossPercent

    fun wattsPerTickFE() = 20.0 * joules.get()
    fun ambientCelsius() = if (SPEC.isLoaded) ambient.get() else ambient.getDefault()

    fun spoolCapacity(voltage: Voltage) = when (voltage) {
        Voltage.LV -> lvCapacity.get()
        Voltage.MV -> mvCapacity.get()
        Voltage.HV -> hvCapacity.get()
        Voltage.EHV -> ehvCapacity.get()
    }

    fun breakerEnabled() = breaker.get()
    fun explosionsEnabled() = explosions.get()
    fun budgetNanos() = budget.get() * 1_000L
}
