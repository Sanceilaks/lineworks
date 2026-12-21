package dev.lineworks.power.network

import net.minecraft.server.level.ServerLevel
import dev.lineworks.power.NodeKind
import dev.lineworks.power.TerminalMode
import dev.lineworks.power.Voltage
import dev.lineworks.power.net.GridDebug
import dev.lineworks.power.physics.Circuit
import dev.lineworks.power.physics.Dispatch
import java.util.UUID

/** Разделяет стороны трансформаторов и отключённые ветви до расчёта токов. */
internal class GridPlan(level: ServerLevel, data: PowerSavedData) {
    // Порты одного напряжения соединены внутри блока. У трансформатора две независимые вершины.
    private class Vertex(val id: UUID) {
        val edges = ArrayList<Edge>()
        var node: PowerNode? = null
        var owner: Branch? = null
        var index = -1
    }

    private class Edge(val span: PowerSpan, val a: Vertex, val b: Vertex)

    private val vertices = Array(Voltage.entries.size) { HashMap<UUID, Vertex>() }
    private val dirty = LinkedHashSet<Vertex>()
    private val members = HashMap<Branch, List<Vertex>>()
    private val branches = ArrayList<Branch>()
    val components: List<Branch> get() = branches
    var rebuilt = 0L
        private set

    init {
        for (span in data.spans.values) if (!span.removed) attach(span)
        refresh(level, data)
    }

    fun branch(id: UUID, voltage: Voltage) = vertices[voltage.ordinal][id]?.owner

    fun invalidate(id: UUID) {
        for (ports in vertices) ports[id]?.let { dirty.add(it) }
    }

    fun attach(span: PowerSpan) {
        val ports = vertices[span.voltage.ordinal]
        val a = ports.getOrPut(span.a) { Vertex(span.a) }
        val b = ports.getOrPut(span.b) { Vertex(span.b) }
        val edge = Edge(span, a, b)
        a.edges.add(edge)
        b.edges.add(edge)
        dirty.add(a)
        dirty.add(b)
    }

    fun detach(span: PowerSpan) {
        span.clearReadings()
        val ports = vertices[span.voltage.ordinal]
        val edge = ports.getValue(span.a).edges.first { it.span === span }
        for (vertex in listOf(edge.a, edge.b)) {
            vertex.edges.remove(edge)
            if (vertex.edges.isEmpty()) ports.remove(vertex.id)
            dirty.add(vertex)
        }
    }

    /** Объединяет изменения за тик. Без изменений не опрашивает блоки и не обходит сеть. */
    fun refresh(level: ServerLevel, data: PowerSavedData) {
        if (dirty.isEmpty()) return
        val trace = GridDebug.trace(level)
        val affected = LinkedHashSet<Branch>()
        for (vertex in dirty) {
            vertex.owner?.let { affected.add(it) }
            val wasOpen = vertex.node == null
            vertex.node = data.nodes[vertex.id]?.takeIf {
                vertex.edges.isNotEmpty() && PowerNetwork.conducts(level, it) &&
                    (it.kind != NodeKind.TERMINAL || it.mode != TerminalMode.OFF)
            }
            // Замкнувшийся контакт мог соединить несколько ранее независимых сетей.
            if (wasOpen && vertex.node != null) {
                for (edge in vertex.edges) {
                    edge.a.owner?.let { affected.add(it) }
                    edge.b.owner?.let { affected.add(it) }
                }
            }
            for (edge in vertex.edges) {
                edge.span.clearReadings()
                trace?.direct?.add(edge.span.id)
            }
        }

        // После разрыва любая часть старой сети может стать отдельной ветвью.
        if (affected.isNotEmpty()) branches.removeAll(affected)
        for (branch in affected) {
            for (span in branch.spans) {
                span.clearReadings()
                trace?.affected?.add(span.id)
            }
            for (vertex in members.remove(branch)!!) {
                vertex.owner = null
                vertex.index = -1
                dirty.add(vertex)
            }
        }
        for (vertex in dirty) {
            if (vertex.node != null && vertex.index < 0) build(vertex, level.gameTime)
        }
        dirty.clear()
        trace?.send(data)
    }

    private fun build(first: Vertex, tick: Long) {
        val start = System.nanoTime()
        val queue = arrayListOf(first)
        val edges = ArrayList<Edge>()
        first.index = 0
        var cursor = 0
        while (cursor < queue.size) {
            val vertex = queue[cursor++]
            for (edge in vertex.edges) {
                val other = if (edge.a === vertex) edge.b else edge.a
                if (other.node == null) continue
                if (other.index < 0) {
                    other.index = queue.size
                    queue.add(other)
                }
                // Оба конца будут посещены, поэтому учитываем провод только со стороны A.
                if (edge.a === vertex) edges.add(edge)
            }
        }
        if (edges.isEmpty()) {
            first.index = -1
            return
        }
        val branch = Branch(
            tick, edges.first().span.voltage,
            Array(queue.size) { queue[it].node!! },
            Array(edges.size) { edges[it].span },
            IntArray(edges.size) { edges[it].a.index },
            IntArray(edges.size) { edges[it].b.index }
        )
        for (vertex in queue) vertex.owner = branch
        members[branch] = queue
        branches.add(branch)
        branch.buildNanos = System.nanoTime() - start
        rebuilt++
    }

    private fun PowerSpan.clearReadings() {
        amps = 0.0
        voltsA = 0.0
        voltsB = 0.0
    }

    class Branch(
        val builtAt: Long,
        val voltage: Voltage,
        val nodes: Array<PowerNode>,
        val spans: Array<PowerSpan>,
        val a: IntArray,
        val b: IntArray
    ) {
        val ports = nodes.indices.filter {
            nodes[it].kind == NodeKind.TERMINAL || nodes[it].kind == NodeKind.TRANSFORMER ||
                nodes[it].kind == NodeKind.STATION_INPUT || nodes[it].kind == NodeKind.STATION_OUTPUT
        }.toIntArray()
        val circuit = Circuit(nodes.size, a, b, DoubleArray(spans.size) { spans[it].ohms })
        val dispatch = Dispatch(circuit, nodes.size, voltage.volts)
        val ledger = spans.minBy { it.id }
        var buildNanos = 0L
        var energized = false
        var sleeping = false
        var nextWake = 0L
        // Один бит на тик. Частоту можно прочитать и у спящей ветви без обхода на каждом тике.
        private var history = 0
        private fun recent(now: Long): Int {
            val elapsed = now - lastProcessed
            return if (elapsed in 0L..19L) (history shl elapsed.toInt()) and 0xFFFFF else 0
        }

        fun updatesIn20Ticks(now: Long) = recent(now).countOneBits()

        // A tick with a real solve counts once even if the solver iterates.
        // Query only for F3/dumps. Idle circuits allocate no history.
        private var solveTimes: LongArray? = null
        private var nextSolve = 0
        fun solveTicks(now: Long) = solveTimes?.count { it > now - 200 && it <= now } ?: 0

        fun recordSolve(now: Long) {
            val times = solveTimes ?: LongArray(200) { Long.MIN_VALUE }.also { solveTimes = it }
            times[nextSolve] = now
            nextSolve = (nextSolve + 1) % times.size
        }

        fun recordUpdate(now: Long, nanos: Long, delivered: Long) {
            history = recent(now) or 1
            lastProcessed = now
            lastNanos = nanos
            lastDelivered = delivered
            updates++
        }

        var updates = 0L
        var lastNanos = 0L
        var lastSpent = 0L
        var lastLoss = 0.0
        var lastDelivered = 0L
        var lastProcessed = Long.MIN_VALUE
        var skipped = false
        var seen: IntArray? = null
    }
}
