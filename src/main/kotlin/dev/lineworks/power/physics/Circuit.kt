package dev.lineworks.power.physics

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * Одна связная цепь с опорным источником в узле 0 и заданными токами потребителей.
 * План принадлежит одному потоку. После изменения соединений нужен новый план.
 * Результат разрешено читать только после успешного расчёта.
 */
class Circuit(
    private val count: Int,
    from: IntArray,
    to: IntArray,
    resistance: DoubleArray
) {
    private val a = from.copyOf()
    private val b = to.copyOf()
    private val ohms = resistance.copyOf()
    // A series line has a fixed resistance between its two ends. Compute it
    // once per topology, independently of vertex numbering or wire direction.
    private val series = if (a.size == count - 1 && count > 1) {
        val degree = IntArray(count)
        for (i in a.indices) {
            degree[a[i]]++
            degree[b[i]]++
        }
        if (degree.all { it in 1..2 }) intArrayOf(degree.indexOf(1), degree.lastIndexOf(1)) else null
    } else null
    private val seriesOhms = if (series == null) 0.0 else ohms.sum()

    fun seriesResistance(limits: IntArray, supply: Long, demand: Long): Double {
        val ends = series ?: return 0.0
        val x = limits[ends[0]].toLong()
        val y = limits[ends[1]].toLong()
        return if (minOf(x, y) == -supply && maxOf(x, y) == demand) seriesOhms else 0.0
    }

    private val blocks: Blocks
    private val pcg: MeshSolver?
    private var drops = DoubleArray(count)
    private var amps = DoubleArray(a.size)
    private var previous = DoubleArray(count)
    private val loads = DoubleArray(count)
    private var block = 0
    private var limit = 0
    private var supply = Double.NaN
    private var shift = 0.0
    private var valid = false
    var wattsLost = 0.0
        private set
    var iterations = 0
        private set
    var cacheHits = 0L
        private set
    var solves = 0L
        private set

    // На коротких линиях округление FE часто чередует несколько одинаковых нагрузок.
    // Меняем готовые массивы местами. У MeshSolver ссылки на них постоянные.
    private class Snapshot(size: Int, edges: Int) {
        var demand = DoubleArray(size)
        var drops = DoubleArray(size)
        var amps = DoubleArray(edges)
        var supply = Double.NaN
        var shift = 0.0
        var loss = 0.0
    }

    private var history: Array<Snapshot>? = null
    private var nextSlot = 0

    private fun exchange(slot: Snapshot) {
        previous = slot.demand.also { slot.demand = previous }
        drops = slot.drops.also { slot.drops = drops }
        amps = slot.amps.also { slot.amps = amps }
        supply = slot.supply.also { slot.supply = if (valid) supply else Double.NaN }
        shift = slot.shift.also { slot.shift = shift }
        wattsLost = slot.loss.also { slot.loss = wattsLost }
    }

    private fun reuseOrReserve(voltage: Double, demand: DoubleArray): Boolean {
        val slots = history ?: run {
            if (!valid) return false
            Array(3) { Snapshot(count, a.size) }.also { history = it }
        }
        for (slot in slots) {
            if (slot.supply == voltage && slot.demand.contentEquals(demand)) {
                exchange(slot)
                valid = true
                cacheHits++
                return true
            }
        }
        if (valid) {
            exchange(slots[nextSlot])
            nextSlot = (nextSlot + 1) % slots.size
        }
        return false
    }

    /** Срок по System.nanoTime(). Проверяется только между шагами итерационного расчёта. */
    var deadlineNanos: Long = Long.MAX_VALUE
    var pending: Boolean = false
        private set

    init {
        require(count > 0 && a.size == b.size && a.size == ohms.size)
        for (e in a.indices) {
            val u = a[e]
            val v = b[e]
            require(u in 0 until count && v in 0 until count && u != v)
            require(ohms[e].isFinite() && ohms[e] > 0)
        }
        blocks = Blocks(count, a, b)
        pcg = if (blocks.hasMesh) MeshSolver(blocks, a, b, ohms, drops, amps, loads) else null
    }

    fun volts(node: Int): Double {
        check(valid)
        return supply + shift - drops[node]
    }

    fun amperes(edge: Int): Double {
        check(valid)
        return amps[edge]
    }

    /**
     * Положительный ток потребляет энергию, отрицательный отдаёт. Нулевой узел
     * компенсирует сумму остальных, поэтому первый элемент вектора всегда нулевой.
     * При нескольких вводах смещаем все потенциалы так, чтобы максимальный был равен номиналу.
     * Лимит итераций действует на каждый сложный блок, iterations считает их сумму.
     * Если возвращено false и pending установлен, повтор с теми же параметрами
     * продолжит расчёт. Изменение срока не сбрасывает уже выполненные шаги.
     */
    fun solve(voltage: Double, demand: DoubleArray, maxIterations: Int = 64): Boolean {
        require(demand.size == count && maxIterations >= 0)
        if (valid && supply == voltage && previous.contentEquals(demand)) {
            cacheHits++
            return true
        }
        if (pcg == null && count <= 64 && reuseOrReserve(voltage, demand)) return true
        if (!pending || supply != voltage || limit != maxIterations || !previous.contentEquals(demand)) {
            pending = false
            valid = false
            wattsLost = 0.0
            iterations = 0
            if (!voltage.isFinite() || voltage <= 0 || demand[0] != 0.0) return false
            var total = 0.0
            for (load in demand) total += abs(load)
            if (!total.isFinite()) return false
            solves++
            pcg?.begin()
            supply = voltage
            limit = maxIterations
            demand.copyInto(previous)
            demand.copyInto(loads)
            drops.fill(0.0)
            block = 0
            if (total == 0.0) {
                amps.fill(0.0)
                valid = true
                shift = 0.0
                return true
            }
        }
        // Вход блока несёт суммарный ток всех его ветвей независимо от того,
        // как этот ток делится между внутренними проводами.
        while (block < blocks.size) {
            val root = blocks.root[block]
            val first = blocks.nodeStart[block]
            val end = blocks.nodeStart[block + 1]
            val edge = blocks.edgeStart[block]
            val length = blocks.edgeStart[block + 1] - edge
            when {
                length == 1 -> {
                    val child = blocks.nodes[first]
                    val e = blocks.edges[edge]
                    amps[e] = if (child == b[e]) loads[child] else -loads[child]
                    drops[child] = loads[child] * ohms[e]
                }
                length == end - first + 1 -> solveRing(root, first, end, edge)
                else -> {
                    val solver = checkNotNull(pcg)
                    if (!pending) solver.start(block)
                    pending = false
                    val before = solver.steps
                    val result = solver.advance(limit, deadlineNanos)
                    iterations += solver.steps - before
                    if (result != MeshResult.SOLVED) {
                        pending = result == MeshResult.PAUSED
                        return false
                    }
                }
            }
            for (i in first until end) loads[root] += loads[blocks.nodes[i]]
            block++
        }
        // Локальные падения рассчитаны относительно входа каждого блока.
        // В обратном порядке потенциал входа уже известен относительно источника.
        for (k in blocks.size - 1 downTo 0) {
            val offset = drops[blocks.root[k]]
            for (i in blocks.nodeStart[k] until blocks.nodeStart[k + 1]) drops[blocks.nodes[i]] += offset
        }
        var balance = 0.0
        shift = 0.0
        var maxDrop = 0.0
        for (i in 1 until count) {
            if (!drops[i].isFinite()) return false
            shift = minOf(shift, drops[i])
            maxDrop = maxOf(maxDrop, drops[i])
            balance += drops[i] * demand[i]
        }
        if (maxDrop - shift >= voltage) return false
        for (e in a.indices) wattsLost += amps[e] * amps[e] * ohms[e]
        if (!wattsLost.isFinite() || !balance.isFinite() || abs(balance - wattsLost) > 1e-6 * max(1.0, balance)) return false
        valid = true
        return true
    }

    // На каждом следующем ребре ток меньше начального на уже отданную нагрузку.
    // Начальный ток находим из условия нулевой суммы падений по замкнутому пути.
    private fun solveRing(root: Int, first: Int, end: Int, edge: Int) {
        var resistance = 0.0
        var consumed = 0.0
        var weighted = 0.0
        for (i in first..end) {
            val r = ohms[blocks.edges[edge + (i - first)]]
            resistance += r
            weighted += consumed * r
            if (i < end) consumed += loads[blocks.nodes[i]]
        }
        var current = weighted / resistance
        var u = root
        for (i in first..end) {
            val e = blocks.edges[edge + (i - first)]
            amps[e] = if (a[e] == u) current else -current
            if (i == end) break
            val v = blocks.nodes[i]
            drops[v] = drops[u] + current * ohms[e]
            current -= loads[v]
            u = v
        }
    }
}

/** Температура после интервала с постоянной средней мощностью нагрева. */
fun conductorTemperature(celsius: Double, ambient: Double, watts: Double, capacity: Double,
                         cooling: Double, seconds: Double): Double {
    require(celsius.isFinite() && ambient.isFinite() && watts.isFinite() && watts >= 0)
    require(capacity.isFinite() && capacity > 0 && cooling.isFinite() && cooling >= 0 && seconds.isFinite() && seconds >= 0)
    if (cooling == 0.0) return celsius + watts * seconds / capacity
    val equilibrium = ambient + watts / cooling
    return equilibrium + (celsius - equilibrium) * exp(-cooling * seconds / capacity)
}
