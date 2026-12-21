package dev.lineworks.power.machine

import dev.lineworks.power.PowerConfig

/** Input energy is stored by the block entity. These transient orders never store FE. */
class StationControl {
    var request = 0
        private set
    var actual = 0
        private set
    var draw = 0
    var capacity = 0
        private set
    var available = 0
        private set
    private var previousDirection = 0
    private var consecutive = 0
    private var samples = 0
    private var totalDraw = 0L
    private var totalAllocated = 0L
    private var totalReceived = 0L
    private var lossFactor = 1.0

    // Called only for a successful delivery. Missing supply and skipped ticks
    // are not conductor losses and must not inflate the next order.
    fun receive(allocated: Int, received: Int) {
        actual = received
        totalAllocated += allocated
        totalReceived += received
    }

    private val changes = ArrayDeque<Long>()
    val updates get() = changes.size

    // Snapshot before dispatch so a newly received FE cannot be spent in the same tick.
    fun begin(now: Long, energy: Int, rate: Int, converting: Boolean) {
        while (changes.isNotEmpty() && changes.first() <= now - 200) changes.removeFirst()
        totalDraw += draw
        samples++
        draw = 0
        actual = 0
        available = minOf(rate * PowerConfig.burstTicks, energy.coerceAtLeast(0))
        val old = request
        val resized = capacity != rate * PowerConfig.storageTicks
        capacity = rate * PowerConfig.storageTicks
        if (resized || samples >= PowerConfig.sampleTicks) {
            if (resized) {
                lossFactor = 1.0
                totalDraw = 0
                samples = 1
            } else if (totalReceived > 0) {
                lossFactor = (totalAllocated.toDouble() / totalReceived)
                    .coerceIn(1.0, 1.0 + PowerConfig.maxLossCompensation / 100.0)
            }
            totalAllocated = 0
            totalReceived = 0
            val efficiency = if (converting) PowerConfig.efficiencyPercent else 100
            val demand = kotlin.math.round(totalDraw * 100.0 * lossFactor / (samples * efficiency))
                .coerceAtMost(rate.toDouble()).toInt()
            val ramp = maxOf(1, rate / PowerConfig.rampDivisor)
            fun threshold(percent: Int) = (capacity.toLong() * percent / 100).toInt()
            val targetEnergy = threshold(PowerConfig.targetPercent)
            val adjustment = (targetEnergy - energy) / PowerConfig.correctionTicks
            val correction = when {
                energy < threshold(minOf(PowerConfig.lowPercent, PowerConfig.targetPercent)) ->
                    adjustment.coerceIn(1, ramp)
                energy > threshold(maxOf(PowerConfig.highPercent, PowerConfig.targetPercent)) ->
                    adjustment.coerceIn(-ramp, -1)
                else -> 0
            }
            val target = (demand + correction).coerceIn(0, rate)
            val relative = (request * PowerConfig.relativeDeadband / 100.0).toInt()
            val deadband = maxOf(1, minOf(rate / PowerConfig.deadbandDivisor, relative))
            val direction = if (target == 0 || kotlin.math.abs(target - request) >= deadband)
                target.compareTo(request) else 0
            // A short interruption can straddle two windows. Only persistent
            // changes reach the upstream grid while the buffer is healthy.
            consecutive = when {
                direction == 0 || resized -> 0
                direction != previousDirection -> 1
                else -> minOf(PowerConfig.confirmationWindows, consecutive + 1)
            }
            if (resized || correction != 0 || consecutive == PowerConfig.confirmationWindows) {
                request = minOf(target, request + ramp)
            }
            previousDirection = direction
            samples = 0
            totalDraw = 0
        }
        request = minOf(request, (capacity - energy).coerceAtLeast(0))
        if (request != old) changes.addLast(now)
    }
}
