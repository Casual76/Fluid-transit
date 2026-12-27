package dev.antigravity.fluidtransit.ui.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.map.FluidGeoFormat
import dev.antigravity.fluidengine.map.FluidGeoPoint
import dev.antigravity.fluidengine.map.icons.Directions
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidCapsuleAction
import dev.antigravity.fluidengine.ui.fluid.FluidFloatingTabBarDefaults
import dev.antigravity.fluidengine.ui.fluid.FluidGlassButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidPressGrip
import dev.antigravity.fluidengine.ui.fluid.FluidTextField
import dev.antigravity.fluidengine.ui.fluid.FluidTextFieldErrorStyle
import dev.antigravity.fluidengine.ui.fluid.FluidToggleRow
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.action.FluidActionState
import dev.antigravity.fluidengine.ui.fluid.action.FluidDropletActionButton
import dev.antigravity.fluidengine.ui.fluid.fluidFormatLocale
import dev.antigravity.fluidengine.ui.fluid.icons.Check
import dev.antigravity.fluidengine.ui.fluid.icons.Close
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.MyLocation
import dev.antigravity.fluidengine.ui.fluid.icons.Star

/** Un luogo scelto: dalla ricerca, da un posto salvato (locale o Account Pampa) o dal tieni-premuto. */
class PlaceRef(
    val name: String,
    val context: String,
    val lat: Double,
    val lon: Double,
    val savedId: Long? = null,
    /**
     * Vero per ogni posto personale dell'utente (locale o condiviso dall'Account Pampa):
     * resta memorizzato nello stato del pannello cosi' «Cosa vede Aria» continua a oscurare
     * nome e indirizzo anche se il permesso Luoghi viene revocato mentre la scheda e' aperta.
     */
    val isPersonal: Boolean = savedId != null,
)

/**
 * «Anche nell'Account Pampa», nel modulo del salvataggio. Null dove non si
 * puo' proporre: senza Pampa Store, o con l'account chiuso al pubblico.
 */
class AccountSaveOption(
    val checked: Boolean,
    /** Che cosa succede accendendolo, o perche' adesso non si puo'. */
    val detail: String,
    val onChange: (Boolean) -> Unit,
)

/**
 * Il pannello del luogo: nome, dove sta, e i due gesti decisi — "Portami
 * qui" che avvia gli itinerari e "Salva" che lo mette fra i tuoi posti.
 * Il salvataggio non apre dialoghi: il pannello si trasforma nel modulo,
 * come ogni altro passaggio di stato di questa superficie.
 */
@Composable
fun PlacePanelContent(
    ref: PlaceRef,
    backdrop: GlassBackdropState,
    onDismiss: () -> Unit,
    onGo: () -> Unit,
    onSave: (label: String) -> Boolean,
    onRemoveSaved: (() -> Unit)? = null,
    /** La scheda si apre gia' sul modulo del nome: chi arriva da "Salva qui" ha gia' scelto. */
    startSaving: Boolean = false,
    accountSave: AccountSaveOption? = null,
    /** "Parti da qui": mette questo punto come ORIGINE del pianificatore. */
    onStartHere: (() -> Unit)? = null,
    /**
     * Si sta scrivendo il nome: chi ospita il pannello lo solleva sopra la
     * tastiera (vedi [keyboardLift]). Sta fuori perche' il sollevamento deve
     * spostare tutto il vetro senza toccarne le misure: uno spazio dentro il
     * pannello, com'era, si accorciava proprio quando serviva — coi caratteri
     * grandi o su una finestra bassa il campo restava sotto la tastiera.
     */
    onEditing: (Boolean) -> Unit = {},
) {
    var saving by remember { mutableStateOf(startSaving) }
    var customLabel by remember { mutableStateOf("") }
    var blankError by remember { mutableStateOf(false) }
    var errorTrigger by remember { mutableIntStateOf(0) }
    val focusManager = LocalFocusManager.current
    val formatLocale = fluidFormatLocale()
    // Quando il luogo arriva da un tocco prolungato sulla mappa senza indirizzo
    // noto, mostriamo le coordinate formattate con FluidGeoFormat (in italiano,
    // D-06) al posto di una riga muta.
    val subtitleText = remember(ref.context, ref.lat, ref.lon, formatLocale) {
        ref.context.ifEmpty {
            runCatching { FluidGeoFormat.display(FluidGeoPoint(ref.lat, ref.lon), formatLocale) }
                .getOrDefault("")
        }
    }
    LaunchedEffect(saving) { onEditing(saving) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { onEditing(false) } }
    // Salvato, il modulo si chiude. La scheda che torna ha lo stesso punto, e
    // quindi la stessa chiave: il suo stato restava in piedi, e dopo "Salva"
    // o "Fatto" il modulo era ancora aperto col nome scritto dentro, senza
    // nessun segno che il posto fosse stato salvato.
    fun salva(nome: String) {
        val trimmed = nome.trim()
        if (trimmed.isEmpty()) {
            blankError = true
            errorTrigger++
            return
        }
        blankError = false
        if (!onSave(trimmed)) return
        saving = false
        customLabel = ""
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp, top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = ref.name,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitleText.isNotEmpty()) {
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        FluidCapsuleAction(
            icon = FluidIcons.Close,
            contentDescription = "Chiudi",
            onClick = onDismiss,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            size = 40.dp,
        )
    }

    if (!saving) {
        PanelButtons(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
            main = { m ->
                FluidButton(
                    text = "Portami qui",
                    style = FluidButtonStyle.Filled,
                    leading = { Icon(FluidIcons.Directions, contentDescription = null) },
                    onClick = onGo,
                    modifier = m,
                )
            },
            side = { m ->
                if (onRemoveSaved != null) {
                    FluidButton(
                        text = "Rimuovi",
                        style = FluidButtonStyle.Tinted,
                        leading = { Icon(FluidIcons.Filled.Star, contentDescription = null) },
                        onClick = onRemoveSaved,
                        modifier = m,
                    )
                } else {
                    FluidButton(
                        text = "Salva",
                        style = FluidButtonStyle.Tinted,
                        leading = { Icon(FluidIcons.Star, contentDescription = null) },
                        onClick = { saving = true },
                        modifier = m,
                    )
                }
            },
        )
        // Su una riga sua: e' l'azione meno frequente delle due, ma e'
        // l'unico modo per far partire un viaggio da qui invece che da dove
        // sei — cosa che fino alla Fase 8 non si poteva fare affatto.
        if (onStartHere != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 14.dp),
            ) {
                FluidButton(
                    text = "Parti da qui",
                    style = FluidButtonStyle.Tinted,
                    leading = { Icon(FluidIcons.MyLocation, contentDescription = null) },
                    onClick = onStartHere,
                    fillWidth = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    } else {
        // Scorre, se non ci sta. Col testo al 200%, o in orizzontale, il modulo e'
        // piu' alto dello schermo: "Salva" usciva dal fondo, e il campo del nome,
        // rimasto senza neanche un pixel, faceva chiudere l'app (il campo
        // dell'engine chiede un'altezza minima piu' grande della massima).
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            // --- il modulo del salvataggio: etichetta pronta o nome libero ----
            //
            // L'interruttore sta sopra i nomi: Casa, Lavoro e Scuola salvano al
            // tocco, e una scelta scritta sotto arriverebbe tardi.
            if (accountSave != null) {
                FluidToggleRow(
                    title = "Anche nell'Account Pampa",
                    subtitle = accountSave.detail,
                    checked = accountSave.checked,
                    onCheckedChange = accountSave.onChange,
                    // La riga porta 16 dp suoi; qui il resto sta a 20.
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            Text(
                text = "Salva come",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            val name: @Composable (String, Modifier) -> Unit = { label, m ->
                FluidButton(
                    text = label,
                    style = FluidButtonStyle.Tinted,
                    onClick = { salva(label) },
                    fillWidth = true,
                    modifier = m,
                    // Dentro una colonna che scorre: impilati riempiono il modulo, e un
                    // dito che parte da un tasto deve poterlo trascinare.
                    grip = FluidPressGrip.YieldsToScroll,
                )
            }
            val names = listOf("Casa", "Lavoro", "Scuola")
            if (LocalDensity.current.fontScale > STACK_BUTTONS_ABOVE) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (label in names) name(label, Modifier.fillMaxWidth())
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (label in names) name(label, Modifier.weight(1f))
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Campo testo R35 dentro il pannello di vetro (`glass = false` ed
                // `errorStyle = Inline` per evitare vetro-su-vetro e doppie superfici
                // rifrattive dentro `BottomGlassPanel`), con goccia `x` e scossa
                // d'errore su invio a nome vuoto.
                FluidTextField(
                    value = customLabel,
                    onValueChange = {
                        customLabel = it
                        if (blankError && it.isNotBlank()) blankError = false
                    },
                    placeholder = "Oppure un nome tuo…",
                    singleLine = true,
                    glass = false,
                    clearDroplet = true,
                    isError = blankError,
                    supportingText = if (blankError) "Scrivi un nome per questo posto" else null,
                    errorTrigger = errorTrigger,
                    errorStyle = FluidTextFieldErrorStyle.Inline,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    // "Fatto" sulla tastiera chiudeva la tastiera e basta: il
                    // nome restava li', scritto, e per salvarlo si doveva
                    // cercare "Salva" — che con la tastiera aperta era
                    // coperto. Ora fa quello che fa il tasto accanto, con la
                    // sua stessa regola: senza un nome mostra la pillola di
                    // errore, con un nome salva subito.
                    keyboardActions = KeyboardActions(
                        onDone = {
                            focusManager.clearFocus()
                            salva(customLabel)
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                FluidDropletActionButton(
                    label = "Salva",
                    successLabel = "Salvato",
                    state = FluidActionState.Idle,
                    icon = FluidIcons.Check,
                    style = FluidGlassButtonStyle.Filled(fill = MaterialTheme.colorScheme.primary),
                    backdrop = backdrop,
                    onClick = {
                        focusManager.clearFocus()
                        salva(customLabel)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        // Il modulo sale sopra la tastiera.
        //
        // Toccando il campo del nome la tastiera si prendeva gli ultimi
        // 260-300 dp dello schermo, e il pannello — che siede 90 dp sopra la
        // barra di sistema, appena sopra la tab bar, e non sa niente della
        // tastiera, perche' l'app e' a tutto schermo e la tastiera arriva
        // solo come margine — restava coperto tranne la testata: sparivano la
        // riga Casa/Lavoro/Scuola, il campo e "Salva", e si scriveva alla
        // cieca. In orizzontale il pannello era coperto per intero.
        //
        // Si alza di quanto la tastiera SPORGE oltre il punto in cui il
        // pannello gia' sta (`keyboardLift`), non di tutta la sua altezza:
        // sommarla al margine lasciava piu' di 90 dp di vetro vuoto fra il
        // modulo e la tastiera. Sta qui e non nell'host della mappa perche'
        // vale solo per questa scheda — una tastiera aperta da un'altra parte
        // non deve sollevare gli altri pannelli — e vale solo mentre si
        // compila. Il vetro si allunga verso l'alto e il fondo resta dov'e',
        // sotto la tastiera; in orizzontale la testata esce dallo schermo e
        // restano visibili il campo e "Salva", che sono in fondo.
        // Il sollevamento lo fa chi ospita il pannello: vedi [onEditing].
    }
    Spacer(Modifier.height(6.dp))
}

/**
 * A che distanza dal fondo, sopra la barra di sistema, siede questo pannello.
 *
 * E' il numero di MapScreen (`ContentInset + 10.dp`, lo stesso di ogni
 * pannello che non e' in modalita' linea): se la' cambia, cambia anche qui,
 * altrimenti il modulo si alza troppo poco o troppo.
 */
internal val PLACE_PANEL_RESTING_MARGIN = FluidFloatingTabBarDefaults.ContentInset + 10.dp

/**
 * Di quanto alzare il modulo perche' la tastiera non lo copra.
 *
 * Il fondo del pannello sta a [restingMargin] sopra la barra di sistema; la
 * tastiera comincia a [ime] dal fondo dello schermo, barra compresa, quindi
 * quella barra si toglie una volta sola. Quando la tastiera e' piu' bassa del
 * pannello non c'e' niente da alzare, e il risultato non e' mai negativo.
 * La regola e' la stessa di `listMax`: la tastiera si sottrae UNA volta.
 */
internal fun keyboardLift(ime: Dp, navBar: Dp, restingMargin: Dp): Dp =
    maxOf(ime - navBar - restingMargin, 0.dp)
