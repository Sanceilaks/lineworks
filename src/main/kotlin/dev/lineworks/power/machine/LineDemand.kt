package dev.lineworks.power.machine

import dev.lineworks.power.PowerConfig

/** Replenish actual withdrawals plus a small reserve. The reserve never caps working current. */
object LineDemand {
    fun refill(rate: Int) = (rate / PowerConfig.refillDivisor).coerceAtLeast(1)

    fun terminal(room: Int, rate: Int, withdrawn: Int) =
        minOf(room.coerceAtLeast(0), withdrawn + refill(rate))

    // Replace the previous output including conversion losses, then top up at the input tier.
    fun transformer(room: Int, inputRate: Int, throughput: Int, draw: Int): Int {
        val efficiency = PowerConfig.efficiencyPercent
        val required = (draw * 100L + efficiency - 1) / efficiency + refill(inputRate)
        return minOf(room.coerceAtLeast(0), throughput, required.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
    }

    // Crafts & Additions starts above two ticks of stored work. Charge the real motor
    // reservoir, never synthesize current or debit a second acceleration cost.
    fun motor(rate: Int, running: Int, stored: Int, capacity: Int): Int {
        val target = if (stored <= PowerConfig.motorReserveTicks.toLong() * running) {
            PowerConfig.motorStartTicks.toLong() * running
        } else running.toLong() + refill(rate)
        return target.coerceIn(0L, (capacity - stored).coerceAtLeast(0).toLong()).toInt()
    }
}
