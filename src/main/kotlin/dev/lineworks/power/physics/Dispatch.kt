package dev.lineworks.power.physics

import kotlin.math.roundToLong

/**
 * Согласует целые FE с непрерывными токами. Отрицательный предел — запас источника,
 * положительный — место у потребителя. Порт не может одновременно брать и отдавать.
 * Массивы принадлежат одному плану, операции выполняются последовательно.
 */
class Dispatch(private val circuit: Circuit, size: Int, private val nominal: Double) {
    val limits = IntArray(size)
    val transfer = IntArray(size)
    // Allocation after supply sharing and voltage limiting, before conductor losses.
    val allocated = IntArray(size)
    private val currents = DoubleArray(size)
    private var cursor = 0
    private var retry = 0
    private var savedLimits: IntArray? = null
    private var savedScale = 0.0
    var deferred = false
        private set
    var remainder = 0L
    var spent = 0L
        private set
    var received = 0L
        private set
    var regulatorWatts = 0.0
        private set

    /** При отказе массив выдачи обнуляется. Списывать энергию до успешного решения нельзя. */
    fun calculate(wattsPerFE: Double): Boolean {
        require(wattsPerFE.isFinite() && wattsPerFE > 0 && nominal.isFinite() && nominal > 0)
        spent = 0
        received = 0
        regulatorWatts = 0.0
        var supply = 0L
        var demand = 0L
        for (limit in limits) {
            if (limit < 0) supply -= limit else demand += limit
        }
        var budget = minOf(supply, demand)
        // Past V/(2R) drawing more current reduces delivered power. Cap a
        // point-to-point line at its optimum instead of retrying at half load.
        if (budget > 0) {
            val r = circuit.seriesResistance(limits, supply, demand)
            if (r > 0) budget = minOf(budget, (nominal * nominal / (2 * r * wattsPerFE)).roundToLong())
        }
        val firstAttempt = if (deferred && savedScale == wattsPerFE && limits.contentEquals(savedLimits)) retry else 0
        deferred = false
        if (budget == 0L) {
            transfer.fill(0)
            allocated.fill(0)
            currents.fill(0.0)
            return circuit.solve(nominal, currents)
        }
        // При слишком большом падении напряжения ограничиваем запрос всей сети.
        // Не повторяем решение плохо обусловленного кольца без ограничения числа попыток.
        budget = budget shr firstAttempt
        for (attempt in firstAttempt..5) {
            var sourceCarry = 0L
            var sinkCarry = 0L
            for (offset in limits.indices) {
                val i = (cursor + offset) % limits.size
                val limit = limits[i]
                if (limit < 0) {
                    val value = sourceCarry - limit * budget
                    transfer[i] = -(value / supply).toInt()
                    sourceCarry = value % supply
                } else {
                    val value = sinkCarry + limit * budget
                    transfer[i] = (value / demand).toInt()
                    sinkCarry = value % demand
                }
                currents[i] = transfer[i] * wattsPerFE / nominal
            }
            currents[0] = 0.0
            if (circuit.solve(nominal, currents)) {
                spent = budget
                for (i in transfer.indices) {
                    val amount = transfer[i]
                    allocated[i] = amount
                    val drop = (nominal - circuit.volts(i)).coerceIn(0.0, nominal)
                    if (amount < 0) {
                        // Ввод с меньшим потенциалом рассеивает разницу на регуляторе источника.
                        regulatorWatts += -amount * wattsPerFE * drop / nominal
                    } else if (amount > 0) {
                        val loss = (amount * (drop / nominal) * 1_000_000_000).roundToLong() + remainder
                        remainder = loss % 1_000_000_000
                        transfer[i] -= (loss / 1_000_000_000).toInt()
                        received += transfer[i]
                    }
                }
                // Опоры не должны влиять на очередность распределения неделимых FE.
                do {
                    cursor = (cursor + 1) % limits.size
                } while (if (supply < demand) limits[cursor] <= 0 else limits[cursor] >= 0)
                return true
            }
            if (circuit.pending) return postpone(attempt, wattsPerFE)
            budget /= 2
            if (budget == 0L || circuit.iterations >= 64) break
            if (attempt < 5 && circuit.deadlineNanos != Long.MAX_VALUE && System.nanoTime() - circuit.deadlineNanos >= 0) {
                return postpone(attempt + 1, wattsPerFE)
            }
        }
        transfer.fill(0)
        allocated.fill(0)
        return false
    }

    private fun postpone(attempt: Int, wattsPerFE: Double): Boolean {
        // Запоминаем только номер попытки. При изменении хотя бы одного лимита
        // начинаем с полного запроса, не применяя старое распределение FE.
        transfer.fill(0)
        allocated.fill(0)
        retry = attempt
        savedScale = wattsPerFE
        val snapshot = savedLimits ?: IntArray(limits.size).also { savedLimits = it }
        limits.copyInto(snapshot)
        deferred = true
        return false
    }
}
