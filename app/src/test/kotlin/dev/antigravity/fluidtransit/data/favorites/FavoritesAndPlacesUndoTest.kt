package dev.antigravity.fluidtransit.data.favorites

import dev.antigravity.fluidtransit.data.places.SavedPlaces
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Idempotenza di ripristino per l'Undo in-app (F8.106) su fermate, linee e
 * posti salvati.
 */
class FavoritesAndPlacesUndoTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `addStop e addRoute ripristinano dopo la rimozione senza duplicare`() {
        val fav = Favorites(File(tmp.root, "favorites.json"))
        val stop = Favorites.Stop("1a2b", "Santa Maria Novella")
        val route = Favorites.Route("3c4d", "17", 0xE5484D)

        fav.toggleStop(stop.idHashHex, stop.name)
        fav.toggleRoute(route.idHashHex, route.shortName, route.colorRgb)
        assertEquals(1, fav.stops().size)
        assertEquals(1, fav.routes().size)

        // Rimozione
        fav.toggleStop(stop.idHashHex, stop.name)
        fav.toggleRoute(route.idHashHex, route.shortName, route.colorRgb)
        assertTrue(fav.stops().isEmpty())
        assertTrue(fav.routes().isEmpty())

        // Undo (chiamato due volte per verificare l'idempotenza)
        fav.addStop(stop)
        fav.addStop(stop)
        fav.addRoute(route)
        fav.addRoute(route)
        assertEquals(1, fav.stops().size)
        assertEquals("Santa Maria Novella", fav.stops().single().name)
        assertEquals(1, fav.routes().size)
        assertEquals("17", fav.routes().single().shortName)
    }

    @Test
    fun `addStop e addRoute con indice ripristinano nella posizione originaria`() {
        val fav = Favorites(File(tmp.root, "favorites-order.json"))
        fav.toggleStop("a1", "Prima")
        fav.toggleStop("b2", "Seconda")
        fav.toggleStop("c3", "Terza")
        val second = fav.stops()[1]
        fav.toggleStop(second.idHashHex, second.name)
        assertEquals(listOf("Prima", "Terza"), fav.stops().map { it.name })

        fav.addStop(second, index = 1)
        assertEquals(listOf("Prima", "Seconda", "Terza"), fav.stops().map { it.name })

        fav.toggleRoute("r1", "6", 0x111111)
        fav.toggleRoute("r2", "17", 0x222222)
        fav.toggleRoute("r3", "23", 0x333333)
        val firstRoute = fav.routes()[0]
        fav.toggleRoute(firstRoute.idHashHex, firstRoute.shortName, firstRoute.colorRgb)
        assertEquals(listOf("17", "23"), fav.routes().map { it.shortName })

        fav.addRoute(firstRoute, index = 0)
        assertEquals(listOf("6", "17", "23"), fav.routes().map { it.shortName })
    }

    @Test
    fun `SavedPlaces restore conserva id originale, aggiorna version e non duplica`() {
        val places = SavedPlaces(File(tmp.root, "saved-places.json"))
        places.add("Casa", 43.77, 11.25)
        val saved = places.load().single()
        val versionBeforeRemove = places.version.value

        places.remove(saved.id)
        assertTrue(places.load().isEmpty())
        val versionAfterRemove = places.version.value
        assertTrue(versionAfterRemove > versionBeforeRemove)

        places.restore(saved)
        val versionAfterRestore = places.version.value
        assertTrue("restore deve incrementare version", versionAfterRestore > versionAfterRemove)
        places.restore(saved)
        assertEquals("secondo restore e' idempotente", versionAfterRestore, places.version.value)
        val restored = places.load()
        assertEquals(1, restored.size)
        assertEquals(saved.id, restored.single().id)
        assertEquals("Casa", restored.single().label)
    }

    @Test
    fun `SavedPlaces restore non sovrascrive un posto nuovo salvato con la stessa etichetta`() {
        val places = SavedPlaces(File(tmp.root, "saved-places-collision.json"))
        places.add("Casa", 43.77, 11.25)
        val oldCasa = places.load().single()

        places.remove(oldCasa.id)
        places.add("casa", 43.80, 11.30)
        val newCasa = places.load().single()

        // L'Undo del vecchio salvataggio non deve cancellare la nuova Casa.
        places.restore(oldCasa)
        val current = places.load()
        assertEquals(1, current.size)
        assertEquals(newCasa.id, current.single().id)
        assertEquals(43.80, current.single().lat, 1e-6)
        assertEquals(11.30, current.single().lon, 1e-6)
    }
}
