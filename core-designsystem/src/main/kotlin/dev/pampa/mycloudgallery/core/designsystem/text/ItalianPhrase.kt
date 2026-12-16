package dev.pampa.mycloudgallery.core.designsystem.text

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

/**
 * Una frase italiana con un numero ("12 foto, 3 video") dentro un'interfaccia da destra a sinistra: LRI…PDI sulla frase **intera**, se no il numero
 * finisce dal lato sbagliato. Isolando i singoli numeri si scambierebbero ancora le parti della frase. Da sinistra a destra il testo resta identico.
 */
@Composable
fun italianPhrase(text: String): String = if (LocalLayoutDirection.current == LayoutDirection.Rtl) "\u2066$text\u2069" else text
