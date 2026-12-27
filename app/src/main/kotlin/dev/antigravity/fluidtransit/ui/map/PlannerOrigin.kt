package dev.antigravity.fluidtransit.ui.map

import dev.antigravity.fluidtransit.routing.BundleReader
import dev.antigravity.fluidtransit.routing.OriginText

// Dopo il calcolo la mappa puo' essersi spostata: il centro che diventa
// destinazione e' quello di partenza, anche se nel frattempo arriva il GPS.
internal fun swappedDestination(
    explicit: PlaceRef?,
    fromCenter: Boolean,
    planned: Pair<Double, Double>?,
    location: Pair<Double, Double>?,
    center: Pair<Double, Double>?,
): PlaceRef? {
    if (explicit != null) return explicit
    val here = if (fromCenter) null else location ?: planned
    if (here != null) return PlaceRef(OriginText.ROW_HERE, "", here.first, here.second)
    val point = planned ?: center ?: return null
    return PlaceRef(OriginText.MAP_CENTER, "", point.first, point.second)
}

// L'orologio monotono di Location e' lo stesso del rientro, anche
// se il telefono ha cambiato l'ora durante la pausa.
internal fun locationIfNewer(
    point: Pair<Double, Double>,
    measuredAtNanos: Long,
    afterElapsedNanos: Long?,
): Pair<Double, Double>? = point.takeIf { afterElapsedNanos == null || measuredAtNanos > afterElapsedNanos }

internal fun movedSincePlanning(
    panel: Panel?,
    origin: PlaceRef?,
    from: String,
    planned: Pair<Double, Double>?,
    location: Pair<Double, Double>?,
): Boolean = panel is Panel.Journeys && origin == null && from == OriginText.HERE &&
    planned != null && location != null &&
    BundleReader.haversine(planned.first, planned.second, location.first, location.second) > 200.0
