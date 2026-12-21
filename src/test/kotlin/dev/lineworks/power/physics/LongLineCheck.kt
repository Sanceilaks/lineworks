package dev.lineworks.power.physics

import dev.lineworks.power.Voltage
import kotlin.math.abs

/** Fixed FE/t offer and matching demand. Include the last, possibly shorter, span. */
fun checkLongLines(report: Boolean) {
    val wattsPerFE = 1.25
    fun run(tier: Voltage, meters: Int, offer: Int, ticks: Int = 100): Double {
        val n = (meters + tier.defaultSpan - 1) / tier.defaultSpan
        val resistance = DoubleArray(n) { tier.ohms(minOf(tier.defaultSpan, meters - it * tier.defaultSpan)) }
        val circuit = Circuit(n + 1, IntArray(n) { it }, IntArray(n) { it + 1 }, resistance)
        val dispatch = Dispatch(circuit, n + 1, tier.volts)
        dispatch.limits[0] = -offer
        dispatch.limits[n] = offer
        var delivered = 0L
        repeat(ticks) {
            check(dispatch.calculate(wattsPerFE))
            delivered += dispatch.received
        }
        val amps = dispatch.spent * wattsPerFE / tier.volts
        val loss = amps * amps * tier.ohms(meters) / wattsPerFE
        check(abs(circuit.wattsLost / wattsPerFE - loss) < 1e-6)
        check(abs(circuit.volts(n) - (tier.volts - amps * tier.ohms(meters))) < 1e-6)
        check(abs(delivered - ticks * (dispatch.spent - loss)) < 1.00001)
        if (report) println("LINE $tier $meters $offer ${dispatch.spent} $amps ${circuit.volts(n)} $loss ${delivered.toDouble()/ticks}")
        return dispatch.spent - loss
    }
    for ((tier, fraction) in Voltage.entries.zip(listOf(.20, .24, .35, .04))) {
        val sent = tier.defaultRate
        check(abs(run(tier, 100, sent) / sent - (1 - fraction)) < 1e-6)
        check(abs(run(tier, 100, sent / 2) * 2 / sent - (1 - fraction / 2)) < 1e-6)
    }
    run(Voltage.HV, 38, 2217, 10000)
    for (meters in listOf(100, 1000, 5000, 10000, 12000, 12500, 20000)) {
        for (rate in listOf(2217, 131072, 245760)) run(Voltage.HV, meters, rate)
    }
    val max = run(Voltage.HV, 10000, 245760)
    check(max >= run(Voltage.HV, 10000, 122880))
    val demo = listOf(Voltage.MV, Voltage.HV, Voltage.EHV).map { run(it, 300, 3800) }
    check(demo[0] < demo[1] && demo[1] < demo[2])
    // Compare the same input including both 1% conversions on the EHV route.
    for (meters in listOf(25, 50, 100, 414, 500)) {
        for (sent in listOf(2000, 4000, 8000, 16000, 24000, 52000)) {
            val direct = run(Voltage.HV, meters, sent)
            val converted = run(Voltage.EHV, meters, sent * 99 / 100) * .99
            if (sent == 2000 && meters <= 100) check(direct > converted)
            if (sent >= 8000 && meters >= 50) check(converted > direct)
            if (sent == 52000 && meters == 100) {
                check(direct in 37500.0..37600.0)
                check(converted in 50700.0..50800.0)
            }
        }
    }
    val mv = run(Voltage.MV, 1000, 16000)
    val hv = run(Voltage.HV, 1000, 16000)
    check(hv * .99 > mv)
}
