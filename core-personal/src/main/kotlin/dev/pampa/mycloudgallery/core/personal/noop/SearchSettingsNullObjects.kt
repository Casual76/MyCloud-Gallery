package dev.pampa.mycloudgallery.core.personal.noop

import dev.pampa.mycloudgallery.core.personal.contract.FullHashPersonalSettings
import dev.pampa.mycloudgallery.core.personal.contract.MotionPersonalSettings
import dev.pampa.mycloudgallery.core.personal.contract.SearchOrderSetting
import dev.pampa.mycloudgallery.core.personal.contract.SearchPersonalSettings
import dev.pampa.mycloudgallery.core.personal.contract.TextReadingChoice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// Fase 6 / R35 Fase 5 (`D-R35-1`): i null-object delle impostazioni personali della ricerca.
// Con OCR 100% locale (Tesseract 5, zero telemetria) il default e' `TextReadingChoice.DEFAULT`; nessuna scelta si salva.

object NoSearchPersonalSettings : SearchPersonalSettings {
  override val textReading: StateFlow<TextReadingChoice> = MutableStateFlow(TextReadingChoice.DEFAULT)

  override suspend fun setTextReading(choice: TextReadingChoice) = Unit

  override val searchOrder: StateFlow<SearchOrderSetting> = MutableStateFlow(SearchOrderSetting.RECENT)

  override suspend fun setSearchOrder(order: SearchOrderSetting) = Unit
}

/** Il default della risposta Q16 (b): l'animazione e' accesa; nessuna scelta si salva. */
object DefaultMotionPersonalSettings : MotionPersonalSettings {
  override val motionAnimation: StateFlow<Boolean> = MutableStateFlow(true)

  override suspend fun setMotionAnimation(on: Boolean) = Unit
}
/** Fase 7 (D27): l'hash completo notturno e' spento; nessuna scelta si salva. */
object DefaultFullHashPersonalSettings : FullHashPersonalSettings {
  override val fullHashNightly: StateFlow<Boolean> = MutableStateFlow(false)

  override suspend fun setFullHashNightly(on: Boolean) = Unit
}
