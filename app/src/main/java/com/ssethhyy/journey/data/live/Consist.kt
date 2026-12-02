/*
 * Feature Module: Live
 * File: Consist.kt
 * Description: What a service's vehicle is made of: how many carriages, how long each is, and what it's called, so the
 * map can draw it to scale along the track.
 *
 * Three sources, chosen in Settings (or all of them in turn):
 *  - The live feed: Transport Victoria's GTFS Realtime vehicle label lists a Metro train's carriage numbers
 *    ("2506T-2545T-711M-712M-789M-790M"), and the number ranges say which train it is (701-848 M and 2501-2572 T are
 *    Siemens Nexas, 9001-9999 are HCMT sets, and so on). A tram's fleet number says its class.
 *  - PTV: the run's vehicle descriptor ("6 Car Xtrapolis", "7 Car HCMT") and the same carriage numbers.
 *  - The model: what usually runs, by mode.
 *
 * Lengths are the real carriage lengths over the couplers, rounded; gaps are the space between carriages.
 */

package com.ssethhyy.journey.data.live

import com.ssethhyy.journey.data.model.TransportMode

/** Where the carriages came from, for Settings and the "about" line. */
enum class ConsistSource(val label: String) {
    AUTO("Best available"),
    LIVE_FEED("Live feed (GTFS)"),
    PTV("PTV"),
    MODEL("Typical train"),
}

/** Which part of the vehicle the live position is from. */
enum class PositionAnchor(val label: String, val fraction: Double) {
    FRONT("Front", 0.0),
    MIDDLE("Middle", 0.5),
    BACK("Back", 1.0),
}

/** What the camera keeps in the middle while following a service. */
enum class CameraAnchor(val label: String) {
    FRONT("Front"),
    MIDDLE("Middle"),
}

/** A vehicle as carriages, front first. */
data class Consist(
    /** Each carriage's length, metres, front first. */
    val carLengths: List<Double>,
    /** The gap between carriages, metres. */
    val gap: Double,
    /** What it is, like "6-car Siemens Nexas". */
    val name: String,
    /** Which source it came from (never [ConsistSource.AUTO]). */
    val source: ConsistSource,
) {
    val cars: Int get() = carLengths.size

    /** Front of the first carriage to the back of the last. */
    val length: Double get() = carLengths.sum() + gap * (carLengths.size - 1).coerceAtLeast(0)
}

/** A kind of train or tram, and its carriages. */
private data class Fleet(val name: String, val carLength: Double, val gap: Double = 0.9)

object ConsistResolver {
    private val HCMT = Fleet("HCMT", 22.9)
    private val SIEMENS = Fleet("Siemens Nexas", 24.2)
    private val XTRAPOLIS = Fleet("X'Trapolis 100", 23.4)
    private val XTRAPOLIS2 = Fleet("X'Trapolis 2.0", 23.4)
    private val COMENG = Fleet("Comeng", 23.9)
    private val VLOCITY = Fleet("VLocity", 25.5, gap = 1.2)
    private val SPRINTER = Fleet("Sprinter", 25.0)
    private val NCLASS = Fleet("N-class set", 23.5, gap = 1.0)

    /** A Metro carriage's number and letter ("711M", "2545T") to its fleet. */
    private fun metroFleet(number: Int): Fleet? = when (number) {
        in 1..212 -> XTRAPOLIS
        in 301..688, in 1001..1199 -> COMENG
        in 701..848, in 2501..2572 -> SIEMENS
        in 851..999, in 1301..1399, in 1601..1699 -> XTRAPOLIS
        in 9001..9999 -> HCMT
        in 1701..1899 -> XTRAPOLIS2
        else -> null
    }

    private val CAR = Regex("^(\\d{1,4})([A-Z]{1,2})$")

    /**
     * A Metro train from its carriage numbers ("2506T-2545T-711M-712M-789M-790M"): one carriage per number, except an
     * HCMT, which names only its two end cars and is always seven.
     */
    fun fromCarNumbers(label: String?, mode: TransportMode, source: ConsistSource): Consist? {
        if (label.isNullOrBlank()) return null
        val parts = label.uppercase().split(Regex("[^0-9A-Z]+")).filter { it.isNotEmpty() }
        return when (mode) {
            TransportMode.TRAIN -> {
                val cars = parts.mapNotNull { CAR.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }
                if (cars.isEmpty()) return null
                val fleets = cars.mapNotNull(::metroFleet)
                val fleet = fleets.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return null
                val count = when {
                    fleet == HCMT -> 7 * ((cars.size + 1) / 2).coerceAtLeast(1)
                    fleet == XTRAPOLIS2 -> 7
                    else -> cars.size
                }.coerceIn(1, 14)
                train(fleet, count, source)
            }
            TransportMode.TRAM -> parts.firstNotNullOfOrNull { it.filter(Char::isDigit).toIntOrNull() }?.let { tram(it, source) }
            else -> null
        }
    }

    /** From PTV's description ("6 Car Xtrapolis", "7 Car HCMT", "3 Car Comeng", "VLocity"). */
    fun fromDescription(description: String?, mode: TransportMode): Consist? {
        val d = description?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        val count = Regex("(\\d{1,2})\\s*-?\\s*car").find(d)?.groupValues?.get(1)?.toIntOrNull()
        val fleet = when {
            "hcmt" in d || "high capacity" in d -> HCMT
            "siemens" in d || "nexas" in d -> SIEMENS
            "xtrapolis 2" in d || "x'trapolis 2" in d || "xtrap 2" in d -> XTRAPOLIS2
            "xtrapolis" in d || "x'trapolis" in d || "xtrap" in d -> XTRAPOLIS
            "comeng" in d -> COMENG
            "vlocity" in d -> VLOCITY
            "sprinter" in d -> SPRINTER
            "n class" in d || "n-class" in d || "locomotive" in d -> NCLASS
            else -> null
        }
        return when {
            fleet == HCMT -> train(HCMT, count ?: 7, ConsistSource.PTV)
            fleet != null -> train(fleet, count ?: defaultCars(fleet), ConsistSource.PTV)
            count != null && (mode == TransportMode.TRAIN || mode == TransportMode.VLINE) ->
                train(if (mode == TransportMode.VLINE) VLOCITY else XTRAPOLIS, count, ConsistSource.PTV)
            else -> null
        }
    }

    /** What usually runs. */
    fun typical(mode: TransportMode): Consist = when (mode) {
        TransportMode.TRAIN -> train(XTRAPOLIS, 6, ConsistSource.MODEL)
        TransportMode.VLINE -> train(VLOCITY, 3, ConsistSource.MODEL)
        TransportMode.TRAM -> Consist(listOf(10.6, 10.6, 10.6), 0.4, "E-class tram", ConsistSource.MODEL)
        TransportMode.BUS, TransportMode.NIGHT_BUS -> Consist(listOf(12.5), 0.0, "Bus", ConsistSource.MODEL)
    }

    /**
     * The consist from the chosen [source]: for [ConsistSource.AUTO], the live feed's carriage numbers, then PTV's,
     * then PTV's description, then the model.
     */
    fun resolve(source: ConsistSource, mode: TransportMode, feedLabel: String?, ptvIds: String?, ptvDescription: String?): Consist = when (source) {
        ConsistSource.LIVE_FEED -> fromCarNumbers(feedLabel, mode, ConsistSource.LIVE_FEED)
        ConsistSource.PTV -> fromCarNumbers(ptvIds, mode, ConsistSource.PTV) ?: fromDescription(ptvDescription, mode)
        ConsistSource.MODEL -> null
        ConsistSource.AUTO -> fromCarNumbers(feedLabel, mode, ConsistSource.LIVE_FEED)
            ?: fromCarNumbers(ptvIds, mode, ConsistSource.PTV)
            ?: fromDescription(ptvDescription, mode)
    } ?: typical(mode)

    private fun defaultCars(fleet: Fleet) = when (fleet) {
        HCMT, XTRAPOLIS2 -> 7
        VLOCITY -> 3
        NCLASS -> 5
        SPRINTER -> 2
        else -> 6
    }

    private fun train(fleet: Fleet, count: Int, source: ConsistSource) =
        Consist(List(count) { fleet.carLength }, fleet.gap, "$count-car ${fleet.name}", source)

    /** A tram by fleet number: its class's length, drawn as its sections. */
    private fun tram(number: Int, source: ConsistSource): Consist? {
        val (name, sections, length) = when (number) {
            in 1..230 -> Triple("Z-class tram", 1, 16.6)
            in 231..300 -> Triple("A-class tram", 1, 15.0)
            in 2001..2132 -> Triple("B-class tram", 2, 23.6)
            in 3001..3036 -> Triple("C-class tram", 3, 23.6)
            in 3501..3538 -> Triple("D1-class tram", 3, 20.0)
            in 5001..5005 -> Triple("C2-class tram", 5, 32.5)
            in 5011..5031 -> Triple("D2-class tram", 5, 29.0)
            in 6001..6200 -> Triple("E-class tram", 3, 33.5)
            in 7001..7200 -> Triple("G-class tram", 3, 33.0)
            else -> return null
        }
        val gap = 0.4
        val each = (length - gap * (sections - 1)) / sections
        return Consist(List(sections) { each }, gap, name, source)
    }
}
