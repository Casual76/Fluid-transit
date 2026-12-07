package dev.antigravity.fluidtransit.ui

import dev.antigravity.fluidengine.ui.page.FluidPageMotion
import dev.antigravity.fluidengine.ui.page.FluidStackChangeKind
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * La pila delle pagine della shell.
 *
 * Le quattro schede vivono dentro [RouteTabsRoot] tramite `FluidTabPages`,
 * quindi non entrano mai nella pila di `FluidPageHost` e non si accumulano
 * cambiando scheda: `FluidPageHost` ospita sempre la radice fissa piu'
 * l'eventuale schermata sopra (stato dei dati o avvisi), che si apre con un
 * push e si chiude con un pop.
 */
class ShellPagesTest {

    @Test
    fun `senza pagine sopra la pila contiene solo la radice delle schede`() {
        assertEquals(listOf(RouteTabsRoot), pageHostStack(above = null))
    }

    @Test
    fun `lo stato dei dati e gli avvisi stanno sopra la radice delle schede`() {
        assertEquals(listOf(RouteTabsRoot, RouteAlerts), pageHostStack(RouteAlerts))
        assertEquals(listOf(RouteTabsRoot, RouteDataStatus), pageHostStack(RouteDataStatus))
    }

    @Test
    fun `aprire e chiudere una pagina sopra le schede e' un push e poi un pop`() {
        val aperta = FluidPageMotion.classifyStackChange(
            old = pageHostStack(null),
            new = pageHostStack(RouteAlerts),
        )
        assertEquals(FluidStackChangeKind.Push, aperta.kind)
        assertEquals(RouteAlerts, aperta.to)

        val chiusa = FluidPageMotion.classifyStackChange(
            old = pageHostStack(RouteAlerts),
            new = pageHostStack(null),
        )
        assertEquals(FluidStackChangeKind.Pop, chiusa.kind)
        assertEquals(RouteTabsRoot, chiusa.to)
    }

    @Test
    fun `le quattro schede della pillola seguono l'ordine Mappa, Oggi, Preferiti, Impostazioni`() {
        assertEquals(listOf(RouteMap, RouteToday, RouteFavorites, RouteSettings), TabRoutes)
        assertEquals(TabRoutes, shellTabs().map { it.route })
    }
}
