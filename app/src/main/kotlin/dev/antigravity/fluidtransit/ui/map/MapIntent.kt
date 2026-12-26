package dev.antigravity.fluidtransit.ui.map

import dev.antigravity.fluidtransit.ui.nav.Deeplink

/**
 * Una richiesta alla mappa da un'altra scheda (Preferiti, Oggi) o da fuori
 * dall'app (un widget, una notifica, un deep link): "aprimi questa cosa".
 * La shell cambia scheda e la mappa la consuma appena il bundle e' pronto.
 */
sealed interface MapIntent {
    /**
     * Portami sulla mappa, senza aprire niente.
     *
     * Serve alle schede vuote: "Oggi si costruisce dai preferiti" e "Niente
     * di salvato" spiegavano il gesto — stella una fermata — ma lasciavano a
     * chi legge il compito di trovare da solo dove si fa. Una scheda vuota
     * che nomina un gesto e non ci porta e' meta' di una risposta.
     */
    data object Home : MapIntent

    /** Scegli un punto muovendo la mappa, e salvalo: "Aggiungi un posto" dei Preferiti. */
    data object PickPoint : MapIntent

    /** Libera il posto alla carta anche se la mappa e' gia' davanti. */
    data object Nav : MapIntent

    class Stop(val idHashHex: String, val name: String) : MapIntent
    class Route(val idHashHex: String) : MapIntent
    class Place(
        val name: String,
        val lat: Double,
        val lon: Double,
        val savedId: Long?,
        val isPersonal: Boolean = savedId != null,
    ) : MapIntent

    /**
     * Un viaggio gia' deciso: la routine che ti ha appena avvisato, aperta
     * sul pianificatore con la sua partenza e il suo arrivo.
     *
     * `fromLat`/`fromLon` nulli vogliono dire "da dove sei adesso", che e'
     * la stessa convenzione di `originRef` dentro la mappa.
     */
    class Journey(
        val fromLat: Double?,
        val fromLon: Double?,
        val toLat: Double,
        val toLon: Double,
        val toName: String,
        /**
         * "depart", "arrive" o "now", e l'istante: quelli della routine.
         * Senza, il pianificatore si apriva su "Parti ora" — la notifica
         * diceva "Esci alle 8:12 per arrivare entro le 9" e il viaggio
         * mostrato era quello di adesso, con un'altra partenza.
         */
        val timeMode: String = "now",
        val timeEpoch: Long = 0L,
    ) : MapIntent
}

/** Gli indirizzi per cui non occorre prima leggere una routine. */
internal fun Deeplink.directMapIntent(): MapIntent? = when (this) {
    is Deeplink.Stop -> MapIntent.Stop(idHashHex, name)
    is Deeplink.Route -> MapIntent.Route(idHashHex)
    Deeplink.Nav -> MapIntent.Nav
    is Deeplink.Journey, Deeplink.Alerts, Deeplink.Today, Deeplink.DataStatus -> null
}
