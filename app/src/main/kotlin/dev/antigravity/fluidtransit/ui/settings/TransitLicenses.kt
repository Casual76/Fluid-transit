package dev.antigravity.fluidtransit.ui.settings

import dev.antigravity.fluidengine.ui.fluid.FluidLicense

/**
 * Le opere che l'APK porta oltre a quelle dell'engine, e dove stanno i
 * sorgenti di Fluid Transit.
 *
 * L'attribuzione e' una condizione di licenza, non una cortesia: la CC-BY dei
 * dati chiede che si vedano, la Apache-2.0 e la BSD chiedono che l'avviso
 * viaggi con la distribuzione, e la GPL-3.0 di quest'app (dal Fluid Engine 3.0,
 * che porta codice di LibrePods) chiede di dire a chi riceve l'APK dove sono i
 * sorgenti. Sta in questa lista perche' e' la pagina che l'utente puo' aprire.
 *
 * Crashlytics non c'e': entra nella build solo se esiste `google-services.json`,
 * che non e' nel repository, e la build che si ricostruisce da qui ne e' libera.
 */
val TransitLicenses: List<FluidLicense> = listOf(
    FluidLicense(
        name = "Fluid Transit",
        author = "Alessio Pampaloni",
        licence = "GPL-3.0",
        url = "https://github.com/Casual76/Fluid-transit",
        role = "Quest'app. I sorgenti sono pubblici e a disposizione di chi ne riceve l'APK.",
    ),
    FluidLicense(
        name = "OkHttp",
        author = "Square, Inc.",
        licence = "Apache License 2.0",
        url = "https://github.com/square/okhttp",
        role = "La rete: orari, tessere della mappa, aggiornamenti.",
    ),
    // Arriva dentro DataStore (dalla 1.1.2 come libreria a parte) e dentro Glance.
    FluidLicense(
        name = "Protocol Buffers",
        author = "Google LLC — Copyright 2008",
        licence = "BSD-3-Clause",
        url = "https://github.com/protocolbuffers/protobuf/blob/main/LICENSE",
        role = "Il formato in cui le impostazioni e i widget salvano i dati.",
        maven = "androidx.datastore:datastore-preferences-external-protobuf",
    ),
    FluidLicense(
        name = "Orari e posizioni dei mezzi",
        author = "Regione Toscana, Autolinee Toscane",
        licence = "CC-BY",
        url = "https://www.regione.toscana.it",
        role = "Fermate, linee, orari e posizioni in tempo reale, rielaborati.",
    ),
    // Stava solo dietro il tasto «i» della mappa, e soltanto in vista ibrida.
    FluidLicense(
        name = "Ortofoto 2013 della Toscana",
        author = "© AGEA (volo BLOM-CGR Parma), Regione Toscana - SIPT",
        licence = "Consultazione via WMS GEOscopio",
        url = "https://www.regione.toscana.it/-/geoscopio-wms",
        role = "La foto aerea della vista ibrida.",
    ),
)
