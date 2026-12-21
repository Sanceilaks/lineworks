package dev.lineworks.power

import net.minecraft.util.StringRepresentable

/** Профиль катушки. Лимит FE относится к буферу оборудования, а нагрев зависит от тока в жиле. */
enum class Voltage(
    private val id: String,
    val defaultSpan: Int,
    val defaultRate: Int,
    val defaultVolts: Double,
    val defaultAmps: Double,
    val defaultLossPercent: Double,
    val wireCount: Int,
    val color: Int
) : StringRepresentable {
    LV("lv", 32, 512, 128.0, 5.0, 20.0, 1, 0xFFB87333.toInt()),
    MV("mv", 64, 4_096, 512.0, 10.0, 24.0, 1, 0xFF2B2B2B.toInt()),
    HV("hv", 128, 65_536, 2048.0, 40.0, 35.0, 3, 0xFFC0C7D1.toInt()),
    EHV("ehv", 256, 524_288, 8192.0, 80.0, 4.0, 3, 0xFFFFCB67.toInt());

    override fun getSerializedName(): String = id

    val volts: Double get() = PowerConfig.volts(this)
    val ratedAmps: Double get() = PowerConfig.ratedAmps(this)
    fun higher() = entries[(ordinal + 1).coerceAtMost(entries.lastIndex)]
    fun maxSpan(): Int = PowerConfig.spanLimit(this)
    fun rate(): Int = PowerConfig.rateLimit(this)
    fun bufferSize(): Int = rate() * PowerConfig.bufferTicks
    // At nominal current, I²R / (VI) equals the target loss over 100 blocks.
    fun ohms(meters: Int) = volts / ratedAmps * PowerConfig.lossPercent(this) * meters / 10_000.0

    companion object {
        fun byId(id: String): Voltage = entries.first { it.id == id }
        val CODEC = StringRepresentable.fromEnum(::values)
    }
}

enum class TerminalMode(private val id: String) : StringRepresentable {
    FROM_MACHINE("from_machine"),
    TO_MACHINE("to_machine"),
    BOTH("both"),
    OFF("off");

    override fun getSerializedName(): String = id

    fun next(): TerminalMode = entries[(ordinal + 1) % entries.size]

    companion object {
        fun byId(id: String): TerminalMode = entries.firstOrNull { it.id == id } ?: OFF
    }
}

enum class NodeKind {
    TERMINAL,
    INSULATOR,
    JUNCTION,
    SUSPENSION,
    TRAVERSE,
    STAND,
    DISCONNECT,
    BREAKER,
    TRANSFORMER,
    STATION_INPUT,
    STATION_OUTPUT;

    val station: Boolean
        get() = this == STATION_INPUT || this == STATION_OUTPUT

    val passive: Boolean
        get() = this == INSULATOR || this == JUNCTION || this == SUSPENSION || this == TRAVERSE || this == STAND

    val needsLoad: Boolean
        get() = station || this == TRANSFORMER || this == BREAKER
}

enum class ContactState {
    WAITING,
    BOUND,
    CHUNK_UNLOADED,
    NO_INTERFACE,
    CONFLICT
}

enum class StopReason(val key: String) {
    NONE("power.stop.none"),
    INCOMPLETE("power.stop.incomplete"),
    NO_FE("power.stop.no_fe"),
    NO_GENERATION("power.stop.no_generation"),
    BUFFER_FULL("power.stop.buffer_full"),
    END_UNLOADED("power.stop.end_unloaded"),
    SWITCH_OPEN("power.stop.switch_open"),
    CLASS_MISMATCH("power.stop.class_mismatch"),
    OVERLOAD("power.stop.overload"),
    SAVE_CONFLICT("power.stop.save_conflict"),
    MACHINE_WAIT("power.stop.machine_wait"),
    MODE_OFF("power.stop.mode_off")
}
