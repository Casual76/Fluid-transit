package dev.antigravity.fluidtransit.ui.map

import android.content.Context
import android.content.SharedPreferences

/**
 * Le scelte che uno fa sulla mappa e si aspetta di ritrovare.
 *
 * Il filtro urbani/extraurbani viveva solo nello stato salvabile della
 * schermata: sopravviveva a una rotazione e non alla chiusura dell'app. Chi
 * lo metteva su "Urbani" lo ritrovava su "Tutti" il giorno dopo, senza che
 * niente glielo dicesse — e' piccolo, ma e' della stessa famiglia del "si
 * comporta in modo diverso ogni volta".
 *
 * Due righe di SharedPreferences, come il modo di viaggio: non serve altro, e
 * un archivio in piu' sarebbe piu' di quello che la cosa vale.
 */
class MapPrefs(context: Context) {

    private val prefs = context.getSharedPreferences("map", Context.MODE_PRIVATE)

    /**
     * Vista stradale o satellite.
     *
     * Come il filtro: e' una scelta, e spariva alla chiusura dell'app.
     */
    var mode: MapCatalog.MapMode
        get() = runCatching {
            MapCatalog.MapMode.valueOf(prefs.getString(KEY_MODE, null) ?: "")
        }.getOrDefault(MapCatalog.MapMode.STREETS)
        set(value) {
            prefs.edit().putString(KEY_MODE, value.name).apply()
        }

    var filter: CategoryFilter
        get() = runCatching { CategoryFilter.valueOf(prefs.getString(KEY_FILTER, null) ?: "") }
            .getOrDefault(CategoryFilter.ALL)
        set(value) {
            prefs.edit().putString(KEY_FILTER, value.name).apply()
        }

    /**
     * L'ultima inquadratura, per riaprire dove si stava guardando.
     *
     * Senza posizione, la mappa ripartiva ogni volta dalla Toscana intera a
     * zoom 7,6 — una vista da cui non si fa niente. Chi ha il permesso della
     * posizione non se ne accorge, perche' la camera lo segue subito; chi non
     * ce l'ha ricominciava da capo ogni volta.
     *
     * Non si salva lo zoom da lontanissimo: se uno ha chiuso l'app guardando
     * tutta la regione, riaprirla li' e' giusto, ma non vale la pena
     * scriverlo.
     */
    val camera: DoubleArray?
        get() {
            val lat = prefs.getFloat(KEY_LAT, Float.NaN).toDouble()
            val lon = prefs.getFloat(KEY_LON, Float.NaN).toDouble()
            val zoom = prefs.getFloat(KEY_ZOOM, Float.NaN).toDouble()
            if (lat.isNaN() || lon.isNaN() || zoom.isNaN()) return null
            return doubleArrayOf(lat, lon, zoom, 0.0, 0.0)
        }

    /**
     * Salva l'inquadratura di una mappa aperta quando le uscite erano [seenWipes].
     *
     * Se nel frattempo ce n'e' stata un'altra non salva: quella mappa si sta chiudendo, e riscriverebbe il
     * posto appena dimenticato.
     */
    fun saveCamera(value: DoubleArray, seenWipes: Int) {
        if (value.size < 3) return
        synchronized(LOCK) {
            if (wipes != seenWipes) return
            prefs.edit()
                .putFloat(KEY_LAT, value[0].toFloat())
                .putFloat(KEY_LON, value[1].toFloat())
                .putFloat(KEY_ZOOM, value[2].toFloat())
                .apply()
        }
    }

    /** Dove si guardava l'ultima volta e' una cosa personale. Falso se non si e' salvato. */
    fun forgetCamera(): Boolean =
        prefs.edit().remove(KEY_LAT).remove(KEY_LON).remove(KEY_ZOOM).commit()

    /** Quante uscite da remoto ha visto questo telefono. */
    val wipes: Int get() = prefs.getInt(KEY_WIPES, 0)

    /**
     * Conta un'uscita: e' il segno che fa ripartire le schermate aperte. L'inquadratura se ne va nella stessa
     * scrittura, perche' fino a qui la mappa aperta poteva averla salvata di nuovo.
     */
    fun countWipe(): Boolean = synchronized(LOCK) {
        prefs.edit().remove(KEY_LAT).remove(KEY_LON).remove(KEY_ZOOM).putInt(KEY_WIPES, wipes + 1).commit()
    }

    /** Chiama [changed], sul thread principale, a ogni uscita. Chi ascolta tiene il risultato e lo chiude. */
    fun onWiped(changed: () -> Unit): AutoCloseable {
        // Il sistema lo tiene con un riferimento debole: senza qualcuno che lo conservi, sparisce da se'.
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == KEY_WIPES) changed()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return AutoCloseable { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    private companion object {
        /** Di tutte le [MapPrefs]: il file e' uno solo, e chi salva e chi dimentica non hanno la stessa. */
        val LOCK = Any()
        const val KEY_WIPES = "wipes"
        const val KEY_FILTER = "filter"
        const val KEY_MODE = "mode"
        const val KEY_LAT = "lat"
        const val KEY_LON = "lon"
        const val KEY_ZOOM = "zoom"
    }
}
