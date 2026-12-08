package dev.pampa.mycloudgallery.core.designsystem.icon

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import dev.antigravity.fluidengine.ui.fluid.icons.AutoAwesome
import dev.antigravity.fluidengine.ui.fluid.icons.CloudUpload
import dev.antigravity.fluidengine.ui.fluid.icons.Delete
import dev.antigravity.fluidengine.ui.fluid.icons.Dns
import dev.antigravity.fluidengine.ui.fluid.icons.Face
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Info
import dev.antigravity.fluidengine.ui.fluid.icons.IosShare
import dev.antigravity.fluidengine.ui.fluid.icons.Key
import dev.antigravity.fluidengine.ui.fluid.icons.Map
import dev.antigravity.fluidengine.ui.fluid.icons.PhotoLibrary
import dev.antigravity.fluidengine.ui.fluid.icons.Schedule
import dev.antigravity.fluidengine.ui.fluid.icons.Search
import dev.antigravity.fluidengine.ui.fluid.icons.Shield
import dev.antigravity.fluidengine.ui.fluid.icons.Tune
import dev.antigravity.fluidengine.ui.fluid.icons.VisibilityOff
import dev.antigravity.fluidengine.ui.fluid.icons.Widgets
import dev.antigravity.fluidengine.ui.fluid.icons.Wifi
import dev.pampa.mycloudgallery.core.designsystem.icon.fluid.AccountCircle
import dev.pampa.mycloudgallery.core.designsystem.icon.fluid.AutoAwesomeMosaic
import dev.pampa.mycloudgallery.core.designsystem.icon.fluid.BatteryChargingFull
import dev.pampa.mycloudgallery.core.designsystem.icon.fluid.Devices
import dev.pampa.mycloudgallery.core.designsystem.icon.fluid.FamilyRestroom
import dev.pampa.mycloudgallery.core.designsystem.icon.fluid.HighQuality
import dev.pampa.mycloudgallery.core.designsystem.icon.fluid.Rule
import dev.pampa.mycloudgallery.core.designsystem.icon.fluid.SdCard
import dev.pampa.mycloudgallery.core.designsystem.icon.fluid.SignalCellularAlt
import dev.pampa.mycloudgallery.core.designsystem.icon.fluid.VpnLock

/** Una voce del vocabolario: il glifo e la famiglia (il colore) di una cosa dell'app. */
@Immutable
data class GalleryIconSpec(val icon: ImageVector, val family: GalleryIconFamily)

/**
 * Il vocabolario delle icone della galleria (I3, fase I; Fluid Engine 4.0 R35: `FluidIcons` peso 500):
 * **la stessa cosa ha lo stesso segno ovunque** (Impostazioni, Backup, Raccolte, fogli).
 * Le icone dicono la cosa (la nuvola con la freccia per il backup, lo scudo per la sicurezza, il volto per le persone) e la famiglia ne da' il
 * colore. Tutte Material Symbols Rounded peso 500 (del catalogo dell'engine o generate da `core-designsystem/gallery-fluid-icons.txt`).
 */
object GalleryIcons {
  // Foto e Libreria.
  val Library = GalleryIconSpec(FluidIcons.PhotoLibrary, GalleryIconFamily.Photos)
  val Collections = GalleryIconSpec(FluidIcons.AutoAwesomeMosaic, GalleryIconFamily.Photos)
  val Quality = GalleryIconSpec(FluidIcons.HighQuality, GalleryIconFamily.Photos)

  // Backup e NAS.
  val Backup = GalleryIconSpec(FluidIcons.CloudUpload, GalleryIconFamily.Backup)
  val Nas = GalleryIconSpec(FluidIcons.Dns, GalleryIconFamily.Backup)
  val ExternalCopy = GalleryIconSpec(FluidIcons.SdCard, GalleryIconFamily.Backup)
  val Schedule = GalleryIconSpec(FluidIcons.Schedule, GalleryIconFamily.Backup)
  val Battery = GalleryIconSpec(FluidIcons.BatteryChargingFull, GalleryIconFamily.Backup)
  val Rules = GalleryIconSpec(FluidIcons.Rule, GalleryIconFamily.Backup)

  // Persone e famiglia.
  val People = GalleryIconSpec(FluidIcons.Face, GalleryIconFamily.People)
  val Family = GalleryIconSpec(FluidIcons.FamilyRestroom, GalleryIconFamily.People)
  val Account = GalleryIconSpec(FluidIcons.AccountCircle, GalleryIconFamily.People)
  val Share = GalleryIconSpec(FluidIcons.IosShare, GalleryIconFamily.People)

  // Ricordi e luoghi.
  val Memories = GalleryIconSpec(FluidIcons.AutoAwesome, GalleryIconFamily.Memories)
  val Map = GalleryIconSpec(FluidIcons.Map, GalleryIconFamily.Places)

  // Ricerca e IA.
  val Search = GalleryIconSpec(FluidIcons.Search, GalleryIconFamily.Search)

  // Sicurezza.
  val Security = GalleryIconSpec(FluidIcons.Shield, GalleryIconFamily.Security)
  val Keys = GalleryIconSpec(FluidIcons.Key, GalleryIconFamily.Security)
  val Hidden = GalleryIconSpec(FluidIcons.VisibilityOff, GalleryIconFamily.Security)

  // Rete.
  val Network = GalleryIconSpec(FluidIcons.Wifi, GalleryIconFamily.Network)
  val Vpn = GalleryIconSpec(FluidIcons.VpnLock, GalleryIconFamily.Network)
  val Cellular = GalleryIconSpec(FluidIcons.SignalCellularAlt, GalleryIconFamily.Network)

  // Sistema.
  val Devices = GalleryIconSpec(FluidIcons.Devices, GalleryIconFamily.System)
  val Widgets = GalleryIconSpec(FluidIcons.Widgets, GalleryIconFamily.System)
  val Advanced = GalleryIconSpec(FluidIcons.Tune, GalleryIconFamily.System)
  val About = GalleryIconSpec(FluidIcons.Info, GalleryIconFamily.System)

  // Pericolo.
  val Delete = GalleryIconSpec(FluidIcons.Delete, GalleryIconFamily.Danger)
}
