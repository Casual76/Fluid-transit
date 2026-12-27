package dev.antigravity.fluidtransit.routing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Le parole di una partenza.
 *
 * Il valore di questi test non e' che le frasi siano queste: e' che siano
 * SOLE. Prima la stessa partenza si leggeva in quattro modi, e nessuno dei
 * quattro posti sapeva degli altri tre.
 */
class DepartureTextTest {

    @Test
    fun `dopo una corsa persa si dice la prossima uguale, o di cercare un'altra strada`() {
        // 14:15 a Roma, cioe' 12:15 UTC d'estate.
        val alle1415 = java.time.ZonedDateTime.of(2026, 9, 30, 14, 15, 0, 0, Ftb.ROME).toEpochSecond()
        assertEquals("la prossima alle 14:15", DepartureText.afterMissed(alle1415))
        assertEquals("cerca un altro percorso", DepartureText.afterMissed(null))
        assertEquals("La 20 è già passata", DepartureText.passedLine("20"))
    }

    private val now = 1_700_000_000L

    private fun row(
        scheduledIn: Int,
        delay: Int? = null,
        certainty: Certainty? = null,
        canceled: Boolean = false,
        monitored: Boolean = false,
        age: Int = 0,
    ) = NextDeparture(
        tripIndex = 1,
        patternIndex = 0,
        routeIndex = 0,
        stopIndex = 0,
        positionInPattern = 0,
        scheduledEpoch = now + scheduledIn,
        delaySeconds = delay,
        certainty = certainty,
        ageSeconds = age,
        canceled = canceled,
        skipped = false,
        monitored = monitored,
        line = "23",
        destination = "Careggi",
        colorRgb = 0x112233,
        stopName = "Piazza Alfa",
    )

    // ------------------------------------------------------------ il numero

    @Test
    fun `sotto l'ora si contano i minuti`() {
        assertEquals("5 min", DepartureText.phrase(row(300), now).headline)
    }

    @Test
    fun `sopra l'ora si passa all'orologio`() {
        // I minuti oltre un'ora non dicono niente a nessuno. E' la regola che
        // la scheda fermata aveva gia' e le altre tre no.
        val p = DepartureText.phrase(row(2 * 3600), now)
        assertTrue(p.headline.contains(":"), "atteso un orario, trovato ${p.headline}")
    }

    @Test
    fun `imminente si dice a parole`() {
        assertEquals("ora", DepartureText.phrase(row(10), now).headline)
    }

    @Test
    fun `il numero mostrato tiene conto del ritardo`() {
        // Cinque minuti di tabella piu' tre di ritardo fanno otto.
        val p = DepartureText.phrase(row(300, delay = 180, certainty = Certainty.DECLARED), now)
        assertEquals("8 min", p.headline)
    }

    // ------------------------------------------------------- la provenienza

    @Test
    fun `una previsione del feed si dichiara come tale`() {
        val p = DepartureText.phrase(row(300, delay = 180, certainty = Certainty.DECLARED), now)
        assertEquals(DepartureText.Tone.ON_TIME, p.tone, "tre minuti non sono un ritardo")
        assertTrue(p.support.startsWith("dal bus"), p.support)
        assertTrue(p.pulse, "una previsione per QUESTA fermata fa pulsare il pallino")
    }

    @Test
    fun `una previsione propagata viene comunque dal feed`() {
        val p = DepartureText.phrase(row(300, delay = 180, certainty = Certainty.PROPAGATED), now)
        assertEquals(DepartureText.Tone.ON_TIME, p.tone)
        assertTrue(p.support.startsWith("dal bus"), p.support)
        assertTrue(!p.pulse, "propagata non e' dichiarata qui: il pallino non pulsa")
    }

    @Test
    fun `una stima nostra si dichiara stima`() {
        // Il tono dice la puntualita', non la provenienza: una stima di tre
        // minuti e' verde come una previsione di tre minuti, e a dire che e'
        // una stima ci pensano le parole sotto.
        val p = DepartureText.phrase(row(300, delay = 180, certainty = Certainty.ESTIMATED), now)
        assertEquals(DepartureText.Tone.ON_TIME, p.tone)
        assertTrue(p.support.startsWith("stimato"), p.support)
    }

    @Test
    fun `un numero vecchio si mostra, ma dice di quando e'`() {
        // L'origine della Regione si ferma: misurato il 16/09, diciotto
        // minuti in piena mattina. Buttare il ritardo faceva tornare tutte le
        // righe all'orario di tabella, e in quella finestra l'app sapeva meno
        // delle ufficiali. Adesso il numero resta e porta la sua eta'.
        val vecchia = DepartureText.phrase(
            row(600, delay = 480, certainty = Certainty.DECLARED, age = 15 * 60),
            now,
        )
        assertTrue(vecchia.support.startsWith("dal bus"), vecchia.support)
        assertTrue(vecchia.support.contains("15 min fa"), vecchia.support)
        // Otto minuti di ritardo sono ambra: il ritardo si dice anche a
        // parole, e prima dell'eta', che su una riga tagliata e' quella che
        // si puo' perdere.
        assertTrue(vecchia.support.contains("di ritardo"), vecchia.support)
        assertTrue(
            vecchia.support.indexOf("di ritardo") < vecchia.support.indexOf("15 min fa"),
            vecchia.support,
        )
        val vecchiaRossa = DepartureText.phrase(
            row(600, delay = 25 * 60, certainty = Certainty.DECLARED, age = 15 * 60),
            now,
        )
        assertTrue(vecchiaRossa.support.contains("di ritardo"), vecchiaRossa.support)

        // Fresca: l'eta' non si dice, si dice l'orario di tabella.
        val fresca = DepartureText.phrase(
            row(600, delay = 480, certainty = Certainty.DECLARED),
            now,
        )
        assertTrue(!fresca.support.contains("fa"), fresca.support)
    }

    @Test
    fun `il colore dice il ritardo, non da dove viene il numero`() {
        // Il difetto che ha fatto cambiare la regola: sulla scheda di un bus
        // si leggeva "+33 min di ritardo" in VERDE, perche' il verde voleva
        // dire "lo dice il mezzo". Per chiunque il verde vuol dire che va
        // tutto bene.
        fun tono(ritardo: Int) =
            DepartureText.phrase(row(3600, delay = ritardo, certainty = Certainty.DECLARED), now).tone

        assertEquals(DepartureText.Tone.ON_TIME, tono(0))
        assertEquals(DepartureText.Tone.ON_TIME, tono(4 * 60 + 59))
        assertEquals(DepartureText.Tone.LATE, tono(5 * 60))
        assertEquals(DepartureText.Tone.LATE, tono(14 * 60))
        assertEquals(DepartureText.Tone.VERY_LATE, tono(15 * 60))
        assertEquals(DepartureText.Tone.VERY_LATE, tono(33 * 60))
    }

    @Test
    fun `senza dati dal vivo si dice che l'orario e' quello di tabella`() {
        val p = DepartureText.phrase(row(300), now)
        assertEquals(DepartureText.Tone.SCHEDULED, p.tone)
        assertEquals("orario da tabella", p.support)
    }

    @Test
    fun `in orario non e' la stessa cosa di non sapere niente`() {
        // Il feed segue la corsa e dice zero: e' un'informazione. Prima le due
        // cose erano indistinguibili perche' si guardava `delay != 0`.
        val puntuale = DepartureText.phrase(row(300, delay = 0, certainty = Certainty.DECLARED), now)
        val ignota = DepartureText.phrase(row(300), now)

        assertTrue(puntuale.support.contains("in orario"), puntuale.support)
        assertTrue(!ignota.support.contains("in orario"), ignota.support)
        assertEquals(DepartureText.Tone.ON_TIME, puntuale.tone)
        assertEquals(DepartureText.Tone.SCHEDULED, ignota.tone)
    }

    @Test
    fun `una corsa seguita che non dichiara un ritardo lo dice`() {
        val p = DepartureText.phrase(row(300, monitored = true), now)
        assertTrue(p.support.contains("in strada"), p.support)
    }

    @Test
    fun `l'orario di tabella resta leggibile accanto a quello vero`() {
        val p = DepartureText.phrase(row(300, delay = 180, certainty = Certainty.DECLARED), now)
        assertTrue(p.support.contains("da tabella alle"), p.support)
    }

    @Test
    fun `un ritardo che conta si dice anche a parole, non solo col colore`() {
        val p = DepartureText.phrase(row(300, delay = 600, certainty = Certainty.DECLARED), now)
        assertEquals(DepartureText.Tone.LATE, p.tone)
        assertTrue(p.support.contains("+10 min di ritardo"), p.support)
        val grave = DepartureText.phrase(row(300, delay = 20 * 60, certainty = Certainty.PROPAGATED), now)
        assertTrue(grave.support.contains("+20 min di ritardo"), grave.support)
    }

    @Test
    fun `previsto non vuol piu' dire due cose opposte`() {
        // Nel vocabolario di prima "previsto" era sia l'orario di tabella
        // ("previsto 14:32") sia l'assenza di dati dal vivo ("orario
        // previsto"): i due significati fra cui la persona deve distinguere,
        // chiamati con la stessa parola.
        val conLive = DepartureText.phrase(row(300, delay = 60, certainty = Certainty.DECLARED), now)
        val senzaLive = DepartureText.phrase(row(300), now)

        assertTrue(!conLive.support.contains("previst"), conLive.support)
        assertTrue(!senzaLive.support.contains("previst"), senzaLive.support)
    }

    // ------------------------------------------------------------ cancellate

    @Test
    fun `una corsa cancellata lo dice al posto del numero`() {
        val p = DepartureText.phrase(row(300, canceled = true), now)
        assertEquals("Cancellata", p.headline)
        assertEquals(DepartureText.Tone.CANCELED, p.tone)
        assertTrue(!p.pulse)
    }

    @Test
    fun `cancellata vince anche se c'e' un ritardo`() {
        val p = DepartureText.phrase(
            row(300, delay = 180, certainty = Certainty.DECLARED, canceled = true), now,
        )
        assertEquals("Cancellata", p.headline)
    }

    // --------------------------------------------------------- la riga corta

    @Test
    fun `la forma corta usa le stesse parole`() {
        assertEquals("23 fra 5 min", DepartureText.compact(row(300), now))
        // Senza "fra", "6 3 min" si legge come un numero solo: le linee a
        // una cifra sono fra le piu' usate, e "ora" invece sta da sola.
        assertEquals("23 ora", DepartureText.compact(row(10), now))
        assertEquals("23 cancellata", DepartureText.compact(row(300, canceled = true), now))
    }

    @Test
    fun `la forma corta passa all'orologio come quella lunga`() {
        val compact = DepartureText.compact(row(2 * 3600), now)
        assertTrue(compact.contains(":"), compact)
        assertTrue(compact.contains("alle "), "l'orologio si presenta con 'alle': $compact")
    }

    // ------------------------------------------------ la provenienza globale

    @Test
    fun `un tabellone dichiara la provenienza migliore che ha`() {
        fun board(vararg rows: NextDeparture) = DepartureBoard(0, "Alfa", now, rows.toList())

        assertEquals(
            "dal bus",
            DepartureText.boardSource(
                board(
                    row(300, delay = 60, certainty = Certainty.DECLARED),
                    row(600, delay = 20, certainty = Certainty.DECLARED),
                ),
            ),
        )
        assertEquals(
            "stimati",
            DepartureText.boardSource(
                board(row(300, delay = 60, certainty = Certainty.ESTIMATED), row(600)),
            ),
        )
        assertEquals("orari da tabella", DepartureText.boardSource(board(row(300), row(600))))
    }

    @Test
    fun `un tabellone misto non promette piu' di quello che ha`() {
        // Con dieci righe in memoria e sei a schermo, bastava che una riga
        // nascosta venisse dal feed perche' il piede dicesse "dal bus" sopra
        // sei righe che dicevano tutte "orario da tabella". Una contraddizione
        // dentro lo stesso pannello, a due centimetri di distanza.
        fun board(vararg rows: NextDeparture) = DepartureBoard(0, "Alfa", now, rows.toList())

        assertEquals(
            "in parte dal bus",
            DepartureText.boardSource(
                board(row(300, delay = 60, certainty = Certainty.DECLARED), row(600)),
            ),
        )
        assertEquals(
            "dal bus",
            DepartureText.boardSource(
                board(
                    row(300, delay = 60, certainty = Certainty.DECLARED),
                    row(600, delay = 30, certainty = Certainty.PROPAGATED),
                ),
            ),
        )
        assertEquals("orari da tabella", DepartureText.boardSource(board()))
    }

    @Test
    fun `il riassunto guarda le righe che si vedono, non quelle calcolate`() {
        // Il widget ne calcola cinque e ne disegna due: il piede riassumeva
        // tutte e cinque, e sulla home si leggeva "in parte dal bus" sopra
        // due righe che dicevano tutt'e due "orario da tabella".
        val righe = listOf(
            row(300),
            row(600),
            row(900, delay = 60, certainty = Certainty.DECLARED),
        )
        assertEquals("in parte dal bus", DepartureText.boardSource(righe))
        assertEquals("orari da tabella", DepartureText.boardSource(righe.take(2)))
    }

    // --------------------------------------- la stessa fermata, dall'altro lato

    @Test
    fun `una fermata lungo la corsa si legge come una partenza`() {
        // E' lo stesso fatto guardato dall'altro lato: "quando passa di qui"
        // e "dove passa questo" devono dire le stesse identiche parole. La
        // scheda corsa scriveva "previsto 14:32" dove la scheda fermata
        // scrive "da tabella alle 14:32".
        for (c in listOf(
            Certainty.DECLARED,
            Certainty.PROPAGATED,
            Certainty.ESTIMATED,
            null,
        )) {
            val delay = if (c == null) null else 180
            val dalla = DepartureText.phrase(row(300, delay = delay, certainty = c), now)
            val lungo = DepartureText.alongTrip(
                scheduledEpoch = now + 300,
                delaySeconds = delay,
                certainty = c,
                nowEpoch = now,
            )
            assertEquals(dalla.headline, lungo.headline, "il numero cambia per $c")
            assertEquals(dalla.support, lungo.support, "le parole cambiano per $c")
            assertEquals(dalla.tone, lungo.tone, "il tono cambia per $c")
            assertEquals(dalla.pulse, lungo.pulse, "il pallino cambia per $c")
        }
    }

    @Test
    fun `una fermata saltata lo dice`() {
        // Il feed lo dichiara (schedule_relationship SKIPPED) e l'app lo
        // sapeva senza mostrarlo: il tabellone della fermata la toglie
        // dall'elenco, ma chi guarda il percorso della corsa deve vederla.
        val p = DepartureText.alongTrip(
            scheduledEpoch = now + 300,
            delaySeconds = 60,
            certainty = Certainty.DECLARED,
            skipped = true,
            nowEpoch = now,
        )
        assertEquals("Non ferma", p.headline)
        assertEquals(DepartureText.Tone.CANCELED, p.tone)
        assertTrue(!p.pulse, "una fermata saltata non pulsa")
    }

    @Test
    fun `una corsa cancellata vince sul resto`() {
        val p = DepartureText.alongTrip(
            scheduledEpoch = now + 300,
            delaySeconds = 60,
            certainty = Certainty.DECLARED,
            canceled = true,
            skipped = true,
            nowEpoch = now,
        )
        assertEquals("Cancellata", p.headline)
    }

    // ------------------------------------------------- perche' questo numero

    @Test
    fun `ogni provenienza ha la sua spiegazione, e nessuna e' vuota`() {
        // Il punto non e' il testo: e' che per ogni stato in cui la riga puo'
        // trovarsi ci sia qualcosa da leggere. Una spiegazione che manca e'
        // peggio di nessun tocco, perche' promette e non mantiene.
        val casi = listOf(
            row(300, delay = 180, certainty = Certainty.DECLARED),
            row(300, delay = 180, certainty = Certainty.PROPAGATED),
            row(300, delay = 180, certainty = Certainty.ESTIMATED),
            row(300, delay = 0, certainty = Certainty.SERVED),
            row(300),
            row(300, monitored = true),
            row(300, canceled = true),
        )
        for (r in casi) {
            val why = DepartureText.why(r, now)
            assertTrue(why.title.isNotBlank(), "titolo vuoto per ${r.certainty}")
            assertTrue(why.lines.isNotEmpty(), "nessuna riga per ${r.certainty}")
            assertTrue(
                why.lines.all { it.isNotBlank() },
                "una riga vuota per ${r.certainty}",
            )
        }
    }

    @Test
    fun `la spiegazione dice sempre l'orario di tabella`() {
        // E' il numero da cui parte tutto: senza, la spiegazione non si
        // aggancia a niente di verificabile.
        val casi = listOf(
            row(300, delay = 180, certainty = Certainty.DECLARED),
            row(300, delay = 180, certainty = Certainty.ESTIMATED),
            row(300),
            row(300, canceled = true),
        )
        for (r in casi) {
            val why = DepartureText.why(r, now)
            assertTrue(
                why.lines.any { it.contains(Times.hhmm(r.scheduledEpoch)) },
                "manca l'orario di tabella per ${r.certainty}: ${why.lines}",
            )
        }
    }

    @Test
    fun `una stima nostra lo dichiara, una previsione del feed no`() {
        val stimata = DepartureText.why(
            row(300, delay = 180, certainty = Certainty.ESTIMATED), now,
        )
        assertTrue(
            stimata.lines.any { it.contains("stimato") },
            "la stima non si dichiara: ${stimata.lines}",
        )

        val dichiarata = DepartureText.why(
            row(300, delay = 180, certainty = Certainty.DECLARED), now,
        )
        assertTrue(
            dichiarata.lines.none { it.contains("stimiamo") },
            "una previsione del feed si spaccia per stima: ${dichiarata.lines}",
        )
    }

    @Test
    fun `una stima in orario non consuma un ritardo che non c'e'`() {
        // Letto su un telefono: "consumandone un pezzo verso il capolinea:
        // in orario". Il risultato sta in una frase sua.
        val zero = DepartureText.why(row(300, delay = 0, certainty = Certainty.ESTIMATED), now)
        assertTrue(zero.lines.none { it.contains("consumandone") }, "${zero.lines}")
        assertTrue(zero.lines.any { it.endsWith("Il risultato, qui: in orario.") }, "${zero.lines}")
    }

    @Test
    fun `propagata spiega da dove arriva il numero`() {
        // E' il caso che l'utente non puo' indovinare: il numero e' del feed,
        // ma non e' di questa fermata.
        val why = DepartureText.why(
            row(300, delay = 180, certainty = Certainty.PROPAGATED), now,
        )
        assertTrue(
            why.lines.any { it.contains("precedente") },
            "non dice che la previsione e' di un'altra fermata: ${why.lines}",
        )
    }

    // ------------------------------------------------------- detta a voce

    @Test
    fun `a voce i minuti seguono subito la linea e la destinazione`() {
        // Nella scheda fermata i minuti erano l'ultima tappa di TalkBack,
        // dopo la pastiglia, la destinazione, "stimato" e il tasto "vola sul
        // bus": il numero per cui si e' aperta la scheda arrivava per ultimo
        // e slegato dalla linea che lo riguarda.
        assertEquals(
            "Linea 23 verso Careggi, fra 5 min, orario da tabella",
            DepartureText.spoken(row(300), now),
        )
        assertEquals(
            "Linea 23 verso Careggi, fra 5 min, dal bus, in orario",
            DepartureText.spoken(row(300, delay = 0, certainty = Certainty.DECLARED), now),
        )
    }

    @Test
    fun `a voce un ritardo che conta si dice e il separatore da occhio no`() {
        // "dal bus · +20 min di ritardo" va bene per chi guarda; letto ad alta
        // voce il punto centrato o sparisce o si pronuncia.
        val s = DepartureText.spoken(
            row(600, delay = 20 * 60, certainty = Certainty.DECLARED), now,
        )
        assertEquals("Linea 23 verso Careggi, fra 30 min, dal bus, +20 min di ritardo", s)
        assertTrue("·" !in s, s)
    }

    @Test
    fun `a voce una stima si dichiara stima e un numero vecchio dice di quando e'`() {
        val stimata = DepartureText.spoken(
            row(300, delay = 180, certainty = Certainty.ESTIMATED), now,
        )
        assertTrue(", stimato, " in stimata, stimata)
        val vecchia = DepartureText.spoken(
            row(600, delay = 480, certainty = Certainty.DECLARED, age = 15 * 60), now,
        )
        assertTrue(vecchia.endsWith("visto 15 min fa"), vecchia)
    }

    @Test
    fun `a voce imminente e orologio si dicono come nella forma corta`() {
        assertEquals(
            "Linea 23 verso Careggi, ora, orario da tabella",
            DepartureText.spoken(row(10), now),
        )
        // Oltre l'ora i minuti non dicono niente: "alle 18:04", con la
        // preposizione, e lo stesso "alle" della riga del widget.
        val tardi = DepartureText.spoken(row(2 * 3600), now)
        assertEquals(
            "Linea 23 verso Careggi, alle ${Times.hhmm(now + 2 * 3600)}, orario da tabella",
            tardi,
        )
        assertTrue(DepartureText.compact(row(2 * 3600), now).endsWith("alle ${Times.hhmm(now + 2 * 3600)}"))
    }

    @Test
    fun `a voce una corsa cancellata non ha un quando`() {
        val s = DepartureText.spoken(row(300, canceled = true), now)
        assertEquals(
            "Linea 23 verso Careggi, cancellata. La corsa delle ${Times.hhmm(now + 300)} non ci sarà",
            s,
        )
    }

    @Test
    fun `a voce la fermata viene prima, con la distanza solo se c'e' la fermata`() {
        // "Qui intorno" mescola le fermate: la riga deve dire da quale parte
        // e quanto dista, e "a 250 m" senza il nome non vuol dire niente.
        assertEquals(
            "Fermata Piazza Alfa, a 250 m. Linea 23 verso Careggi, fra 5 min, orario da tabella",
            DepartureText.spoken(row(300), now, stopLabel = "Piazza Alfa", stopDistance = "a 250 m"),
        )
        assertEquals(
            "Fermata Piazza Alfa. Linea 23 verso Careggi, fra 5 min, orario da tabella",
            DepartureText.spoken(row(300), now, stopLabel = "Piazza Alfa"),
        )
        val senzaNome = DepartureText.spoken(row(300), now, stopDistance = "a 250 m")
        assertTrue(senzaNome.startsWith("Linea 23"), senzaNome)
        assertTrue("250" !in senzaNome, senzaNome)
        assertTrue(DepartureText.spoken(row(300), now, stopLabel = "").startsWith("Linea 23"))
    }

    @Test
    fun `a voce le parole di provenienza sono quelle della riga, non altre`() {
        // La frase a voce non e' un secondo vocabolario: sotto ha la stessa
        // riga di supporto che si vede, cambiata solo nel separatore.
        for (c in listOf(Certainty.DECLARED, Certainty.PROPAGATED, Certainty.ESTIMATED, null)) {
            val r = row(300, delay = if (c == null) null else 600, certainty = c)
            val p = DepartureText.phrase(r, now)
            assertTrue(
                DepartureText.spoken(r, now).endsWith(DepartureText.spokenSupport(p)),
                "la frase a voce cambia la provenienza per $c",
            )
        }
    }

    @Test
    fun `senza collegamento la spiegazione non da' la colpa al feed`() {
        // Col telefono offline una riga da tabella diceva "il feed non parla
        // di questa corsa": una colpa della Regione per un buco nostro.
        val offline = DepartureText.why(row(300), now, DepartureText.LiveLink.NONE)
        assertTrue(offline.lines.none { it.contains("non dice niente") }, "${offline.lines}")
        assertTrue(offline.lines.any { it.contains("non riceve il tempo reale") }, "${offline.lines}")
        val pieno = DepartureText.why(row(300), now)
        assertTrue(pieno.lines.any { it.contains("non dice niente") }, "${pieno.lines}")
    }

    // ------------------------------------------------- il numero vecchio

    @Test
    fun `un numero vecchio dice la sua eta' anche dove la riga di provenienza non c'e'`() {
        // Sul widget piccolo il sottotitolo non si disegna: l'eta' che la
        // frase di supporto scrive deve poter viaggiare da sola.
        val vecchio = row(300, delay = 900, certainty = Certainty.DECLARED, age = 900)
        assertEquals("visto 15 min fa", DepartureText.oldAgeNote(vecchio))
        assertTrue(
            DepartureText.phrase(vecchio, now).support.endsWith(DepartureText.oldAgeNote(vecchio)!!),
            "la nota e la frase di supporto dicono due cose diverse",
        )
    }

    @Test
    fun `un numero fresco, da tabella o di una corsa cancellata non porta nessuna eta'`() {
        val soglia = DepartureText.VECCHIO_SECONDS
        assertEquals(
            null,
            DepartureText.oldAgeNote(
                row(300, delay = 60, certainty = Certainty.DECLARED, age = soglia - 1),
            ),
        )
        assertEquals(
            "visto 10 min fa",
            DepartureText.oldAgeNote(
                row(300, delay = 60, certainty = Certainty.DECLARED, age = soglia),
            ),
        )
        // Senza dato dal vivo l'eta' non significa niente: vale la tabella.
        assertEquals(null, DepartureText.oldAgeNote(row(300, age = 5_000)))
        assertEquals(
            null,
            DepartureText.oldAgeNote(
                row(300, delay = 60, certainty = Certainty.DECLARED, canceled = true, age = 5_000),
            ),
        )
    }

    @Test
    fun `il ritardo in cifre compare insieme al colore, mai prima`() {
        fun breve(delay: Int?) = DepartureText.shortDelay(row(300, delay = delay, certainty = Certainty.DECLARED))
        // Sotto la soglia il bus e' "in orario" anche per il colore.
        assertEquals(null, breve(DepartureText.LATE_SECONDS - 1))
        assertEquals("+5", breve(DepartureText.LATE_SECONDS))
        assertEquals("+15", breve(DepartureText.VERY_LATE_SECONDS))
        assertEquals(null, breve(-600))
        assertEquals(null, DepartureText.shortDelay(row(300)))
        assertEquals(
            null,
            DepartureText.shortDelay(row(300, delay = 900, certainty = Certainty.DECLARED, canceled = true)),
        )
        // Lo stesso numero della frase intera, con lo stesso arrotondamento.
        assertTrue(Times.delayLabel(929).startsWith("${breve(929)} min"), Times.delayLabel(929))
    }

    @Test
    fun `il pallino si spegne per un numero vecchio, in ogni superficie`() {
        // La regola sta nella frase e non nel widget: la scheda fermata, il
        // pannello vicino e quello della corsa leggono la stessa `pulse`.
        val soglia = DepartureText.VECCHIO_SECONDS
        val fresco = row(300, delay = 60, certainty = Certainty.DECLARED, age = soglia - 1)
        val vecchio = row(300, delay = 60, certainty = Certainty.DECLARED, age = soglia)
        assertTrue(DepartureText.phrase(fresco, now).pulse)
        assertTrue(!DepartureText.phrase(vecchio, now).pulse)
    }
}
