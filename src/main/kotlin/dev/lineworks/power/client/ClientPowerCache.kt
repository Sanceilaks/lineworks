package dev.lineworks.power.client

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import dev.lineworks.power.PowerCurve
import dev.lineworks.power.Voltage
import dev.lineworks.power.net.SelectPayload
import dev.lineworks.power.network.SpanView
import java.util.UUID

/** Клиентский кеш пролётов. Сервер остаётся источником истины. */
object ClientPowerCache {
    val spans = LinkedHashMap<UUID, SpanView>()
    var revision: Int = 0
    var select: SelectPayload? = null

    private val scores = mutableMapOf<Pair<BlockPos, Direction>, Double>()

    fun transformerScore(pos: BlockPos, facing: Direction): Double =
        scores.getOrPut(pos to facing) {
            spans.values.sumOf { span ->
                val other = when {
                    span.ax == pos.x && span.ay == pos.y && span.az == pos.z -> BlockPos(span.bx, span.by, span.bz)
                    span.bx == pos.x && span.by == pos.y && span.bz == pos.z -> BlockPos(span.ax, span.ay, span.az)
                    else -> return@sumOf 0.0
                }
                PowerCurve.swapScore(pos, facing, span.voltage, PowerCurve.anchor(other))
            }
        }

    fun clear() {
        scores.clear()
        spans.clear()
        revision = 0
        select = null
    }

    fun applySnapshot(nextRevision: Int, views: List<SpanView>, replace: Boolean = false) {
        if (nextRevision < revision && views.isEmpty() && !replace) return
        scores.clear()
        if (replace) spans.clear()
        views.forEach { spans[it.id] = it }
        revision = maxOf(revision, nextRevision)
    }

    fun applyDelta(nextRevision: Int, add: Boolean, view: SpanView): Boolean {
        if (nextRevision > revision + 1 && revision != 0) return false
        scores.clear()
        if (add) spans[view.id] = view else spans.remove(view.id)
        revision = maxOf(revision, nextRevision)
        return true
    }

    fun selectStart(): BlockPos? = select?.takeIf { it.active }?.let { BlockPos(it.x, it.y, it.z) }
    fun selectVoltage(): Voltage = Voltage.byId(select?.voltage ?: "lv")

    fun occupiedMask(pos: BlockPos): Int {
        var used = 0
        for (span in spans.values) {
            val port = when {
                span.ax == pos.x && span.ay == pos.y && span.az == pos.z -> span.aPort
                span.bx == pos.x && span.by == pos.y && span.bz == pos.z -> span.bPort
                else -> continue
            }
            used = used or (1 shl port)
        }
        return used
    }

    /** Прицел выбирает ближайшее свободное гнездо. У готового провода индекс задаёт сервер. */
    fun previewPort(pos: BlockPos, count: Int, x: Double): Int? {
        return PowerCurve.nearestSocket(count, x, occupiedMask(pos))
    }
}
