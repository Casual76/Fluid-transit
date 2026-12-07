// Generato da tools/icons/gen_fluid_icons.py dall'elenco transit-icons.txt: non modificare a mano.
// Sorgenti: Material Symbols Rounded, peso 500, google/material-design-icons@10ecc14790612ca8fd164e3f4ffe9c16fc50d5b7 (2026-10-23),
// licenza Apache-2.0 (LICENSES/MaterialSymbols.md dell'engine). Un'icona in piu': una riga
// nell'elenco e lo stesso comando con `--app`; con `--check` dice se questo file e' rimasto indietro.

package dev.antigravity.fluidtransit.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons

// Il riquadro di ogni icona e' 24 x 24 come nelle icone Material, cosi' l'API `icon: ImageVector`
// dell'engine non cambia; il nero pieno e' il segnaposto che `Icon` sostituisce con la sua tinta.
private fun icon(name: String, autoMirror: Boolean, vararg paths: String): ImageVector {
  val builder = ImageVector.Builder(
    name = name,
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
    autoMirror = autoMirror,
  )
  for (path in paths) {
    builder.addPath(pathData = addPathNodes(path), fill = SolidColor(Color.Black))
  }
  return builder.build()
}

/** `directions`, al tratto. Nel set per: indicazioni / calcola percorso. Si gira da sola nelle lingue da destra a sinistra. */
val FluidIcons.Directions: ImageVector
  get() = _directions ?: icon("FluidIcons.Directions", true, "M10.26 12.08H13.34V13.32Q13.34 13.71 13.69 13.85Q14.03 14 14.31 13.72L16.23 11.8Q16.58 11.45 16.57 11Q16.57 10.54 16.23 10.2L14.31 8.28Q14.03 8 13.69 8.14Q13.34 8.28 13.34 8.68V9.92H9.18Q8.72 9.92 8.41 10.23Q8.1 10.55 8.1 11V13.99Q8.1 14.44 8.41 14.75Q8.72 15.07 9.18 15.07Q9.63 15.07 9.95 14.75Q10.26 14.44 10.26 13.99V12.08ZM12 22.18Q11.58 22.18 11.16 22.01Q10.75 21.84 10.41 21.5L2.5 13.59Q2.16 13.25 1.99 12.84Q1.82 12.42 1.82 12Q1.82 11.57 1.99 11.16Q2.16 10.75 2.5 10.41L10.41 2.5Q10.75 2.16 11.16 1.99Q11.58 1.81 12 1.81Q12.43 1.81 12.84 1.99Q13.25 2.16 13.59 2.5L21.5 10.41Q21.84 10.75 22.01 11.16Q22.19 11.57 22.19 12Q22.19 12.42 22.01 12.84Q21.84 13.25 21.5 13.59L13.59 21.5Q13.25 21.84 12.84 22.01Q12.43 22.18 12 22.18ZM8.05 15.95L12 19.9L19.9 12L12 4.1L4.1 12L8.05 15.95Z").also { _directions = it }

private var _directions: ImageVector? = null

/** `directions_bus`, al tratto. Nel set per: autobus: fermate, linee, navigazione. */
val FluidIcons.DirectionsBus: ImageVector
  get() = _directionsBus ?: icon("FluidIcons.DirectionsBus", false, "M8.02 19.33V19.72Q8.02 20.39 7.55 20.86Q7.08 21.33 6.41 21.33Q5.74 21.33 5.27 20.86Q4.8 20.38 4.8 19.72V18.15Q4.35 17.63 4.07 17Q3.8 16.36 3.8 15.63V6.05Q3.8 3.88 5.77 2.86Q7.75 1.85 12 1.85Q16.41 1.85 18.31 2.82Q20.2 3.79 20.2 6.05V15.63Q20.2 16.36 19.93 17Q19.65 17.63 19.2 18.15V19.72Q19.2 20.39 18.73 20.86Q18.27 21.33 17.6 21.33Q16.93 21.33 16.46 20.86Q15.98 20.38 15.98 19.72V19.33H8.02ZM12.05 5.13Q14.8 5.13 16.04 5.13Q17.28 5.13 17.65 5.13H6.45Q6.9 5.13 8.14 5.13Q9.38 5.13 12.05 5.13ZM15.93 12.13H8.07Q7.25 12.13 6.66 12.13Q6.07 12.13 6.07 12.13H17.93Q17.93 12.13 17.34 12.13Q16.75 12.13 15.93 12.13ZM6.07 10.13H17.93V7.13H6.07V10.13ZM8.54 16.09Q9.16 16.09 9.6 15.65Q10.04 15.21 10.04 14.59Q10.04 13.96 9.6 13.53Q9.16 13.09 8.54 13.09Q7.91 13.09 7.47 13.53Q7.04 13.96 7.04 14.59Q7.04 15.21 7.47 15.65Q7.91 16.09 8.54 16.09ZM15.46 16.09Q16.09 16.09 16.53 15.65Q16.96 15.21 16.96 14.59Q16.96 13.96 16.53 13.53Q16.09 13.09 15.46 13.09Q14.84 13.09 14.4 13.53Q13.96 13.96 13.96 14.59Q13.96 15.21 14.4 15.65Q14.84 16.09 15.46 16.09ZM6.45 5.13H17.65Q17.28 4.7 16.04 4.41Q14.8 4.13 12.05 4.13Q9.38 4.13 8.14 4.44Q6.9 4.75 6.45 5.13ZM8.07 17.05H15.93Q16.75 17.05 17.34 16.47Q17.93 15.88 17.93 15.05V12.13H6.07V15.05Q6.07 15.88 6.66 16.47Q7.25 17.05 8.07 17.05Z").also { _directionsBus = it }

private var _directionsBus: ImageVector? = null

/** `directions_walk`, al tratto. Nel set per: tratti a piedi negli itinerari e nella navigazione. Si gira da sola nelle lingue da destra a sinistra. */
val FluidIcons.DirectionsWalk: ImageVector
  get() = _directionsWalk ?: icon("FluidIcons.DirectionsWalk", true, "M10.95 15.1L9.36 22.22Q9.27 22.6 8.96 22.85Q8.65 23.09 8.24 23.09Q7.71 23.09 7.38 22.68Q7.05 22.28 7.16 21.76L9.68 9.03L8.03 9.67V12Q8.03 12.46 7.72 12.78Q7.4 13.09 6.94 13.09Q6.48 13.09 6.16 12.78Q5.84 12.46 5.84 12V8.99Q5.84 8.64 6.03 8.36Q6.22 8.09 6.54 7.95L11.01 6.07Q11.38 5.91 11.78 5.89Q12.18 5.87 12.55 5.99Q12.92 6.12 13.24 6.35Q13.56 6.59 13.77 6.95L14.78 8.55Q15.1 9.05 15.54 9.48Q15.97 9.92 16.52 10.24Q16.86 10.44 17.26 10.59Q17.67 10.74 18.08 10.82Q18.52 10.9 18.8 11.22Q19.09 11.54 19.09 12Q19.09 12.46 18.76 12.77Q18.44 13.07 17.98 13.01Q16.6 12.81 15.5 12.17Q14.39 11.53 13.57 10.63L13 13.47L14.75 15.12Q14.92 15.29 15 15.5Q15.09 15.72 15.09 15.95V22Q15.09 22.46 14.78 22.78Q14.46 23.09 14 23.09Q13.54 23.09 13.22 22.78Q12.91 22.46 12.91 22V16.66L10.95 15.1ZM13.57 5.41Q12.7 5.41 12.09 4.8Q11.48 4.18 11.48 3.31Q11.48 2.45 12.09 1.84Q12.7 1.23 13.57 1.23Q14.44 1.23 15.05 1.84Q15.67 2.45 15.67 3.31Q15.67 4.18 15.05 4.8Q14.44 5.41 13.57 5.41Z").also { _directionsWalk = it }

private var _directionsWalk: ImageVector? = null

/** `explore`, al tratto. Nel set per: bussola e orientamento mappa. */
val FluidIcons.Explore: ImageVector
  get() = _explore ?: icon("FluidIcons.Explore", false, "M12 13Q11.58 13 11.29 12.71Q11 12.42 11 12Q11 11.58 11.29 11.29Q11.58 11 12 11Q12.42 11 12.71 11.29Q13 11.58 13 12Q13 12.42 12.71 12.71Q12.42 13 12 13ZM12 22.2Q9.88 22.2 8.02 21.4Q6.16 20.6 4.78 19.22Q3.4 17.84 2.6 15.98Q1.8 14.12 1.8 12Q1.8 9.88 2.6 8.02Q3.4 6.16 4.78 4.78Q6.16 3.4 8.02 2.6Q9.88 1.8 12 1.8Q14.12 1.8 15.98 2.6Q17.84 3.4 19.22 4.78Q20.6 6.16 21.4 8.02Q22.2 9.88 22.2 12Q22.2 14.12 21.4 15.98Q20.6 17.84 19.22 19.22Q17.84 20.6 15.98 21.4Q14.12 22.2 12 22.2ZM12 19.93Q15.33 19.93 17.63 17.63Q19.93 15.33 19.93 12Q19.93 8.67 17.63 6.37Q15.33 4.07 12 4.07Q8.67 4.07 6.37 6.37Q4.07 8.67 4.07 12Q4.07 15.33 6.37 17.63Q8.67 19.93 12 19.93ZM7.44 17.05L13.66 14.24Q13.85 14.15 14 14Q14.15 13.85 14.24 13.66L17.05 7.44Q17.17 7.2 16.99 7.01Q16.8 6.83 16.56 6.95L10.34 9.76Q10.15 9.85 10 10Q9.85 10.15 9.76 10.34L6.95 16.56Q6.83 16.8 7.01 16.99Q7.2 17.17 7.44 17.05Z").also { _explore = it }

private var _explore: ImageVector? = null

/** `flag`, al tratto. Nel set per: arrivo a destinazione nella navigazione. Si gira da sola nelle lingue da destra a sinistra. */
val FluidIcons.Flag: ImageVector
  get() = _flag ?: icon("FluidIcons.Flag", true, "M7.07 14.2V20.07Q7.07 20.54 6.74 20.87Q6.41 21.2 5.93 21.2Q5.46 21.2 5.13 20.87Q4.8 20.54 4.8 20.07V4.93Q4.8 4.46 5.13 4.13Q5.46 3.8 5.93 3.8H13.23Q13.63 3.8 13.94 4.05Q14.25 4.31 14.34 4.71L14.57 5.8H19.07Q19.54 5.8 19.87 6.13Q20.2 6.46 20.2 6.93V15.07Q20.2 15.54 19.87 15.87Q19.54 16.2 19.07 16.2H13.77Q13.37 16.2 13.06 15.95Q12.75 15.69 12.66 15.29L12.43 14.2H7.07ZM14.72 13.93H17.93V8.07H13.62Q13.22 8.07 12.91 7.81Q12.6 7.56 12.51 7.16L12.28 6.07H7.07V11.93H13.38Q13.78 11.93 14.09 12.19Q14.4 12.44 14.49 12.84L14.72 13.93Z").also { _flag = it }

private var _flag: ImageVector? = null

/** `landscape`, al tratto. Nel set per: filtro linee extraurbane. */
val FluidIcons.Landscape: ImageVector
  get() = _landscape ?: icon("FluidIcons.Landscape", false, "M3.09 18.09Q2.38 18.09 2.07 17.46Q1.76 16.84 2.18 16.27L6.09 11.06Q6.27 10.83 6.51 10.72Q6.75 10.61 7 10.61Q7.26 10.61 7.49 10.72Q7.73 10.83 7.91 11.06L11.48 15.81H18.64L14 9.66L12.59 11.53Q12.24 11.99 11.79 12Q11.33 12.01 10.99 11.76Q10.65 11.5 10.54 11.06Q10.42 10.62 10.77 10.16L13.09 7.06Q13.27 6.83 13.51 6.72Q13.74 6.61 14 6.61Q14.26 6.61 14.49 6.72Q14.73 6.83 14.91 7.06L21.82 16.27Q22.24 16.84 21.93 17.46Q21.62 18.09 20.91 18.09H3.09ZM11.67 15.81H14H18.64H11.48H11.14Q11.28 15.81 11.49 15.81Q11.69 15.81 11.94 15.81Q12.57 15.81 12.85 15.81Q13.13 15.81 12.75 15.81H11.67ZM5.24 15.81H8.76L7 13.46L5.24 15.81ZM5.24 15.81H7H8.76H5.24Z").also { _landscape = it }

private var _landscape: ImageVector? = null

/** `location_city`, al tratto. Nel set per: filtro linee urbane. */
val FluidIcons.LocationCity: ImageVector
  get() = _locationCity ?: icon("FluidIcons.LocationCity", false, "M2.72 19V9Q2.72 8.06 3.39 7.39Q4.06 6.72 5 6.72H8.72V5.83Q8.72 5.39 8.89 4.98Q9.06 4.57 9.37 4.26L10.38 3.25Q11.04 2.59 12 2.59Q12.96 2.59 13.62 3.25L14.62 4.25Q14.93 4.57 15.1 4.98Q15.28 5.4 15.28 5.85V10.73H19Q19.94 10.73 20.61 11.39Q21.28 12.06 21.28 13V19Q21.28 19.94 20.61 20.61Q19.94 21.28 19 21.28H5Q4.06 21.28 3.39 20.61Q2.72 19.94 2.72 19ZM5 19H7V17H5V19ZM5 15H7V13H5V15ZM5 11H7V9H5V11ZM11 19H13V17H11V19ZM11 15H13V13H11V15ZM11 11H13V9H11V11ZM11 7H13V5H11V7ZM17 19H19V17H17V19ZM17 15H19V13H17V15Z").also { _locationCity = it }

private var _locationCity: ImageVector? = null

/** `near_me`, al tratto. Nel set per: fermate vicine e avvio percorso. */
val FluidIcons.NearMe: ImageVector
  get() = _nearMe ?: icon("FluidIcons.NearMe", false, "M9.79 14.11L3.24 11.46Q2.87 11.31 2.7 11.02Q2.53 10.72 2.53 10.4Q2.53 10.08 2.71 9.78Q2.9 9.49 3.27 9.34L18.96 3.47Q19.3 3.33 19.62 3.41Q19.94 3.5 20.16 3.72Q20.39 3.95 20.48 4.27Q20.57 4.58 20.42 4.92L14.55 20.63Q14.41 20.99 14.11 21.18Q13.81 21.37 13.49 21.37Q13.18 21.37 12.88 21.19Q12.58 21.02 12.44 20.65L9.79 14.11ZM13.44 17.11L17.41 6.47L6.78 10.45L11.55 12.33L13.44 17.11Z").also { _nearMe = it }

private var _nearMe: ImageVector? = null
