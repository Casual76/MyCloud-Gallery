// Generato da tools/icons/gen_fluid_icons.py dall'elenco gallery-fluid-icons.txt: non modificare a mano.
// Sorgenti: Material Symbols Rounded, peso 500, google/material-design-icons@10ecc14790612ca8fd164e3f4ffe9c16fc50d5b7 (2026-10-23),
// licenza Apache-2.0 (LICENSES/MaterialSymbols.md dell'engine). Un'icona in piu': una riga
// nell'elenco e lo stesso comando con `--app`; con `--check` dice se questo file e' rimasto indietro.

package dev.pampa.mycloudgallery.core.designsystem.icon.fluid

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

/** `auto_awesome_mosaic`, pieno. Nel set per: scheda Raccolte nella tab bar (mosaico distinto da PhotoLibrary). */
val FluidIcons.Filled.AutoAwesomeMosaic: ImageVector
  get() = _autoAwesomeMosaicFilled ?: icon("FluidIcons.Filled.AutoAwesomeMosaic", false, "M11.05 21.2H5.07Q4.13 21.2 3.46 20.54Q2.8 19.87 2.8 18.93V5.07Q2.8 4.13 3.46 3.46Q4.13 2.8 5.07 2.8H11.05V21.2ZM12.95 11.05V2.8H18.93Q19.87 2.8 20.54 3.46Q21.2 4.13 21.2 5.07V11.05H12.95ZM12.95 21.2V12.95H21.2V18.93Q21.2 19.87 20.54 20.54Q19.87 21.2 18.93 21.2H12.95Z").also { _autoAwesomeMosaicFilled = it }

private var _autoAwesomeMosaicFilled: ImageVector? = null
