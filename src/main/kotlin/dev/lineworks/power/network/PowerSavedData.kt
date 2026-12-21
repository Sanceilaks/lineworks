package dev.lineworks.power.network

import net.minecraft.core.BlockPos
import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.saveddata.SavedData
import dev.lineworks.power.NodeKind
import dev.lineworks.power.PowerCurve
import dev.lineworks.power.StopReason
import dev.lineworks.power.TerminalMode
import dev.lineworks.power.Voltage
import java.util.UUID

/**
 * Серверный реестр узлов и пролётов одного измерения.
 * Выгрузка чанка не удаляет записи. Индексы восстанавливаются при чтении.
 */
class PowerSavedData : SavedData() {
    var version: Int = VERSION
    var revision: Int = 1
    var incompatible: Boolean = false
    private var original: CompoundTag? = null
    internal var grid: GridPlan? = null
    internal val loadedInputs = linkedSetOf<UUID>()
    internal val hot = LinkedHashSet<PowerSpan>()
    internal var heatReady = false
    val nodes = LinkedHashMap<UUID, PowerNode>()
    val spans = LinkedHashMap<UUID, PowerSpan>()
    val diagnostics = mutableListOf<String>()
    val journal = mutableListOf<String>()
    private val byPos = HashMap<BlockPos, UUID>()
    private val byChunk = HashMap<Long, MutableSet<UUID>>()
    private val byNode = HashMap<UUID, MutableList<PowerSpan>>()
    internal var routes: RoutePlan? = null
    private val tickNanos = LongArray(200)
    private var cursor = 0
    private var samples = 0

    internal fun recordTick(nanos: Long) {
        tickNanos[cursor] = nanos
        cursor = (cursor + 1) % tickNanos.size
        if (samples < tickNanos.size) samples++
    }

    fun performance(): Component {
        val times = tickNanos.copyOf(samples)
        if (times.isEmpty()) return Component.translatable("power.cmd.no_data")
        times.sort()
        val components = grid?.components.orEmpty()
        val rebuilt = grid?.rebuilt ?: 0L
        val sleeping = components.count { it.sleeping }
        return Component.translatable("power.cmd.performance", nodes.size, spans.size, routes?.searches ?: 0,
            samples, times[times.size / 2] / 1000, times[(times.size * 95 - 1) / 100] / 1000, times.last() / 1000)
            .append("\n").append(Component.translatable("power.cmd.grid", components.size, rebuilt, sleeping))
    }

    /** После смены режима, загрузки или выгрузки контакта проверяем все его напряжения в следующем расчёте. */
    fun invalidateGrid(id: UUID) {
        grid?.invalidate(id)
    }

    fun nodeAt(pos: BlockPos): PowerNode? = byPos[pos]?.let(nodes::get)

    /** Пролёты узла без удалённых связей. Представление действительно до следующего изменения сети. */
    fun spansOf(id: UUID): List<PowerSpan> = byNode[id].orEmpty()

    fun portBusy(id: UUID, port: Int): Boolean = spansOf(id).any {
        !it.removed && ((it.a == id && it.aPort == port) || (it.b == id && it.bPort == port))
    }

    fun duplicate(a: UUID, aPort: Int, b: UUID, bPort: Int): Boolean = spansOf(a).any {
        !it.removed && (
            (it.a == a && it.aPort == aPort && it.b == b && it.bPort == bPort) ||
                (it.a == b && it.aPort == bPort && it.b == a && it.bPort == aPort) ||
                (it.a == a && it.b == b) || (it.a == b && it.b == a)
            )
    }

    fun addNode(node: PowerNode) {
        nodes[node.id] = node
        byPos[node.pos] = node.id
        invalidateGrid(node.id)
        bump()
    }

    fun removeNode(id: UUID): List<PowerSpan> {
        invalidateGrid(id)
        val removed = spansOf(id).toList()
        removed.forEach { detach(it) }
        nodes.remove(id)?.let { byPos.remove(it.pos) }
        bump()
        return removed
    }

    fun addSpan(span: PowerSpan) {
        spans[span.id] = span
        nodes[span.a]?.ports?.getOrNull(span.aPort)?.used = true
        nodes[span.b]?.ports?.getOrNull(span.bPort)?.used = true
        index(span)
        grid?.attach(span)
        bump()
    }

    fun removeSpan(id: UUID): PowerSpan? {
        val span = spans[id] ?: return null
        detach(span)
        bump()
        return span
    }

    /**
     * Переносит конец пролёта на другой свободный порт того же узла.
     * Занятость портов пересчитывается сразу, чтобы следующее назначение не село в то же гнездо.
     */
    fun reseat(span: PowerSpan, nodeId: UUID, newPort: Int): Boolean {
        if (span.removed || span.id !in spans) return false
        val current = when (nodeId) {
            span.a -> span.aPort
            span.b -> span.bPort
            else -> return false
        }
        if (current == newPort) return false
        if (portBusy(nodeId, newPort)) return false
        val node = nodes[nodeId] ?: return false
        if (node.ports.none { it.index == newPort && it.voltage == span.voltage }) return false
        if (span.a == nodeId) span.aPort = newPort else span.bPort = newPort
        refreshPorts(span.a)
        refreshPorts(span.b)
        bump()
        return true
    }

    fun spansIntersecting(chunk: ChunkPos): List<PowerSpan> =
        byChunk[chunk.toLong()]?.mapNotNull(spans::get)?.filter { !it.removed } ?: emptyList()

    fun view(span: PowerSpan): SpanView? {
        val a = nodes[span.a] ?: return null
        val b = nodes[span.b] ?: return null
        val open = isOpen(a) || isOpen(b)
        return SpanView(span.id, a.pos.x, a.pos.y, a.pos.z, b.pos.x, b.pos.y, b.pos.z,
            span.voltage, open, span.aPort, span.bPort)
    }

    fun isolate(message: String) {
        if (message !in diagnostics) diagnostics += message
        setDirty()
    }

    override fun save(tag: CompoundTag, registries: HolderLookup.Provider): CompoundTag {
        original?.let { return it.copy() }
        tag.putInt("version", version)
        tag.putInt("revision", revision)
        tag.putBoolean("incompatible", incompatible)
        val nodeList = ListTag()
        for (node in nodes.values) nodeList.add(writeNode(node))
        tag.put("nodes", nodeList)
        val spanList = ListTag()
        for (span in spans.values) if (!span.removed) spanList.add(writeSpan(span))
        tag.put("spans", spanList)
        tag.put("diagnostics", stringList(diagnostics))
        tag.put("journal", stringList(journal.takeLast(64)))
        return tag
    }

    private fun bump() {
        routes = null
        revision++
        setDirty()
    }

    private fun refreshPorts(id: UUID) {
        val node = nodes[id] ?: return
        node.ports.forEach { it.used = portBusy(id, it.index) }
    }

    fun reindex() {
        grid = null
        routes = null
        byNode.clear()
        byPos.clear()
        byChunk.clear()
        for (node in nodes.values) byPos[node.pos] = node.id
        for (span in spans.values) if (!span.removed) index(span)
    }

    private fun index(span: PowerSpan) {
        byNode.getOrPut(span.a) { ArrayList() }.add(span)
        byNode.getOrPut(span.b) { ArrayList() }.add(span)
        forChunks(span) { byChunk.getOrPut(it) { mutableSetOf() }.add(span.id) }
    }

    private fun detach(span: PowerSpan) {
        grid?.detach(span)
        hot.remove(span)
        spans.remove(span.id)
        span.removed = true
        for (id in listOf(span.a, span.b)) {
            val adjacent = byNode[id] ?: continue
            adjacent.remove(span)
            if (adjacent.isEmpty()) byNode.remove(id)
            refreshPorts(id)
        }
        forChunks(span) { key ->
            val bucket = byChunk[key]
            if (bucket != null) {
                bucket.remove(span.id)
                if (bucket.isEmpty()) byChunk.remove(key)
            }
        }
    }

    private inline fun forChunks(span: PowerSpan, visit: (Long) -> Unit) {
        val a = nodes[span.a] ?: return
        val b = nodes[span.b] ?: return
        val (min, max) = PowerCurve.bounds(a.pos, b.pos)
        for (cx in (min.x shr 4)..(max.x shr 4)) {
            for (cz in (min.z shr 4)..(max.z shr 4)) visit(ChunkPos.asLong(cx, cz))
        }
    }

    companion object {
        const val VERSION = 1
        const val NAME = "lineworks_power"

        fun get(level: ServerLevel): PowerSavedData =
            level.dataStorage.computeIfAbsent(Factory(::PowerSavedData, ::load, null), NAME)

        fun load(tag: CompoundTag, registries: HolderLookup.Provider): PowerSavedData {
            val data = PowerSavedData()
            val version = tag.getInt("version")
            if (version != VERSION || tag.getBoolean("incompatible")) {
                data.incompatible = true
                data.original = tag.copy()
                data.diagnostics += "incompatible version $version"
                return data
            }
            data.version = VERSION
            data.revision = tag.getInt("revision").coerceAtLeast(1)
            val seenPos = HashSet<BlockPos>()
            for (entry in tag.getList("nodes", Tag.TAG_COMPOUND.toInt())) {
                val node = readNode(entry as CompoundTag) ?: continue
                if (data.nodes.containsKey(node.id) || !seenPos.add(node.pos)) {
                    data.isolate("duplicate node ${node.id} at ${node.pos}")
                    continue
                }
                data.nodes[node.id] = node
            }
            val seenSpan = HashSet<UUID>()
            val occupied = HashSet<Pair<UUID, Int>>()
            for (entry in tag.getList("spans", Tag.TAG_COMPOUND.toInt())) {
                val span = readSpan(entry as CompoundTag) ?: continue
                if (!seenSpan.add(span.id) || data.spans.containsKey(span.id)) {
                    data.isolate("duplicate span ${span.id}")
                    continue
                }
                if (span.a !in data.nodes || span.b !in data.nodes) {
                    data.isolate("orphan span ${span.id}")
                    continue
                }
                if (span.meters <= 0) {
                    data.isolate("invalid length ${span.id}")
                    continue
                }
                val a = span.a to span.aPort
                val b = span.b to span.bPort
                if (span.a == span.b || a in occupied || b in occupied ||
                    data.nodes.getValue(span.a).ports.none { it.index == span.aPort && it.voltage == span.voltage } ||
                    data.nodes.getValue(span.b).ports.none { it.index == span.bPort && it.voltage == span.voltage }
                ) {
                    data.isolate("invalid or occupied ports ${span.id}")
                    continue
                }
                occupied.add(a)
                occupied.add(b)
                data.spans[span.id] = span
            }
            data.diagnostics += readStrings(tag.getList("diagnostics", Tag.TAG_STRING.toInt()))
            data.journal += readStrings(tag.getList("journal", Tag.TAG_STRING.toInt()))
            data.reindex()
            data.nodes.keys.forEach { id ->
                data.nodes[id]?.ports?.forEach { it.used = data.portBusy(id, it.index) }
            }
            return data
        }

        private fun writeNode(node: PowerNode) = CompoundTag().apply {
            putUUID("id", node.id)
            putInt("x", node.pos.x); putInt("y", node.pos.y); putInt("z", node.pos.z)
            putString("kind", node.kind.name)
            putString("facing", node.facing)
            putString("mode", node.mode.serializedName)
            putBoolean("closed", node.closed)
            putBoolean("tripped", node.tripped)
            node.breaker?.let {
                putInt("breakerAmps", it.setting)
                putDouble("breakerHeat", it.heat)
                putLong("breakerTick", it.lastTick)
            }
            putBoolean("stepUp", node.stepUp)
            putInt("conversionRemainder", node.conversionRemainder)
            node.conflict?.let { putString("conflict", it) }
            putLong("lastFlow", node.lastFlow)
            putLong("lastTick", node.lastTick)
            putString("stop", node.stop.name)
            val ports = ListTag()
            for (port in node.ports) {
                ports.add(CompoundTag().apply {
                    putInt("index", port.index)
                    putString("voltage", port.voltage.serializedName)
                })
            }
            put("ports", ports)
        }

        private fun readNode(tag: CompoundTag): PowerNode? = try {
            val ports = mutableListOf<PortState>()
            for (entry in tag.getList("ports", Tag.TAG_COMPOUND.toInt())) {
                val port = entry as CompoundTag
                ports += PortState(port.getInt("index"), Voltage.byId(port.getString("voltage")))
            }
            PowerNode(
                id = tag.getUUID("id"),
                pos = BlockPos(tag.getInt("x"), tag.getInt("y"), tag.getInt("z")),
                kind = NodeKind.valueOf(tag.getString("kind")),
                facing = tag.getString("facing"),
                ports = ports,
                mode = TerminalMode.byId(tag.getString("mode")),
                closed = tag.getBoolean("closed"),
                tripped = tag.getBoolean("tripped"),
                stepUp = if (tag.contains("stepUp")) tag.getBoolean("stepUp") else true,
                conversionRemainder = tag.getInt("conversionRemainder").coerceIn(0, 99),
                conflict = tag.getString("conflict").ifBlank { null },
                lastFlow = tag.getLong("lastFlow"),
                lastTick = tag.getLong("lastTick"),
                stop = runCatching { StopReason.valueOf(tag.getString("stop")) }.getOrDefault(StopReason.NONE)
            ).also { node ->
                node.breaker?.let {
                    if (tag.contains("breakerAmps")) it.setting = tag.getInt("breakerAmps")
                    it.heat = tag.getDouble("breakerHeat").coerceIn(0.0, 1.0)
                    if (tag.contains("breakerTick")) it.lastTick = tag.getLong("breakerTick")
                }
            }
        } catch (_: Exception) {
            null
        }

        private fun writeSpan(span: PowerSpan) = CompoundTag().apply {
            putUUID("id", span.id)
            putUUID("a", span.a); putInt("ap", span.aPort)
            putUUID("b", span.b); putInt("bp", span.bPort)
            putString("voltage", span.voltage.serializedName)
            putInt("meters", span.meters)
            putBoolean("paid", span.paid)
            putLong("lossRemainder", span.lossRemainder)
            putDouble("temperature", span.temperature)
            putInt("overloadTicks", span.overloadTicks)
        }

        private fun readSpan(tag: CompoundTag): PowerSpan? = try {
            PowerSpan(
                tag.getUUID("id"), tag.getUUID("a"), tag.getInt("ap"),
                tag.getUUID("b"), tag.getInt("bp"),
                Voltage.byId(tag.getString("voltage")),
                tag.getInt("meters"), tag.getBoolean("paid")
            ).also {
                it.lossRemainder = tag.getLong("lossRemainder").coerceIn(0L, 999_999_999L)
                it.overloadTicks = tag.getInt("overloadTicks").coerceIn(0, 2400)
                if (tag.contains("temperature")) {
                    it.temperature = tag.getDouble("temperature").takeIf { t -> t.isFinite() } ?: 20.0
                }
            }
        } catch (_: Exception) {
            null
        }

        private fun stringList(values: List<String>) = ListTag().also { list ->
            values.forEach { list.add(net.minecraft.nbt.StringTag.valueOf(it)) }
        }

        private fun readStrings(list: ListTag) = (0 until list.size).map { list.getString(it) }

        fun isOpen(node: PowerNode): Boolean =
            (node.kind == NodeKind.DISCONNECT || node.kind == NodeKind.BREAKER) && (!node.closed || node.tripped)
    }
}
