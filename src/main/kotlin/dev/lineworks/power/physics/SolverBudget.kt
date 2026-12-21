package dev.lineworks.power.physics

/**
 * Один срок на все измерения. Первая готовая сеть получает ход даже после дорогой
 * перестройки схемы. Остальные ждут следующего тика, если время уже вышло.
 */
class SolverBudget {
    var deadline = Long.MAX_VALUE
        private set
    private var started = false

    fun begin(now: Long, nanos: Long) {
        deadline = now + nanos
        started = false
    }

    fun admit(now: Long): Boolean {
        if (started && now - deadline >= 0) return false
        started = true
        return true
    }
}
