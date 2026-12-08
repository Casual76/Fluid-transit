package dev.antigravity.fluidtransit.data.diagnostics

import dev.antigravity.fluidengine.diagnostics.FluidPrivacyScrubber
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Fotografia strettamente tecnica dello stato trasporti per la sezione
 * «Stato trasporti» di `engine-feedback` (`FluidReportSections.add("transit", ...)`).
 *
 * Non contiene mai coordinate GPS, nomi di fermate/posti salvati, etichette di
 * routine, nomi o identificativi account, token o IP: solo conteggi e stati di
 * salute utili a diagnosticare problemi su bundle, realtime e sincronizzazione.
 */
data class TransitDiagnosticSnapshot(
    val bundleState: String,
    val bundleBuildDate: String? = null,
    val bundleStops: Int? = null,
    val bundleRoutes: Int? = null,
    val bundleTrips: Int? = null,
    val placesIndexState: String,
    val online: Boolean,
    val rtProxyEnabled: Boolean,
    val rtSource: String,
    val vehiclesCount: Int,
    val delaysCount: Int,
    val feedAgeSeconds: Long? = null,
    val predictionsActive: Boolean,
    val canceledTripsCount: Int,
    val favoriteStopsCount: Int,
    val favoriteRoutesCount: Int,
    val savedPlacesCount: Int,
    val sharedPlacesCount: Int,
    val activeRoutinesCount: Int,
    val navigationActive: Boolean,
    val travelMode: String,
    val accountConnected: Boolean,
    val syncPendingCount: Int,
    val syncLastFailureCode: String? = null,
)

private val BUILD_DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ITALY)

fun formatBundleBuildDate(buildIdSeconds: Long?): String? {
    if (buildIdSeconds == null || buildIdSeconds <= 0L) return null
    return runCatching {
        Instant.ofEpochSecond(buildIdSeconds).atZone(ZoneId.of("Europe/Rome")).format(BUILD_DATE_FMT)
    }.getOrNull()
}

fun buildTransitDiagnosticReport(snapshot: TransitDiagnosticSnapshot): String {
    val lines = buildList {
        add("Orari: ${snapshot.bundleState}")
        snapshot.bundleBuildDate?.let { add("Build orari: $it") }
        if (snapshot.bundleStops != null && snapshot.bundleRoutes != null && snapshot.bundleTrips != null) {
            add("Rete nel bundle: ${snapshot.bundleStops} fermate, ${snapshot.bundleRoutes} linee, ${snapshot.bundleTrips} corse")
        }
        add("Indice indirizzi: ${snapshot.placesIndexState}")
        add("Rete dispositivo: ${if (snapshot.online) "online" else "offline"}")
        add("Proxy realtime: ${if (snapshot.rtProxyEnabled) "attivo" else "spento (feed diretti)"}")
        add(
            "Fonte realtime: ${snapshot.rtSource} (${snapshot.vehiclesCount} mezzi, ${snapshot.delaysCount} ritardi" +
                (snapshot.feedAgeSeconds?.let { ", ${it} s fa" } ?: "") + ")",
        )
        add("Previsioni fermata: ${if (snapshot.predictionsActive) "attive" else "non presenti"}")
        add("Corse cancellate nel feed: ${snapshot.canceledTripsCount}")
        add(
            "Archivi locali (solo conteggi): ${snapshot.favoriteStopsCount} fermate, " +
                "${snapshot.favoriteRoutesCount} linee, ${snapshot.savedPlacesCount} posti, " +
                "${snapshot.sharedPlacesCount} luoghi account, ${snapshot.activeRoutinesCount} routine attive",
        )
        add("Navigazione attiva: ${if (snapshot.navigationActive) "si" else "no"} (modo ${snapshot.travelMode})")
        add(
            "Sincronizzazione account: ${if (snapshot.accountConnected) "collegato" else "solo locale"}, " +
                "in attesa: ${snapshot.syncPendingCount}" +
                (snapshot.syncLastFailureCode?.let { ", ultimo stato: $it" } ?: ""),
        )
    }
    return FluidPrivacyScrubber.scrub(lines.joinToString("\n"))
}
