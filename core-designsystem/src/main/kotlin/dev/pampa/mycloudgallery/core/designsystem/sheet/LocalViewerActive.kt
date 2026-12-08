package dev.pampa.mycloudgallery.core.designsystem.sheet

import androidx.compose.runtime.compositionLocalOf

/**
 * Vero finché il viewer globale a tutto schermo è aperto sopra la galleria.
 * Consente ai fogli modali non bloccanti ospitati in `FluidGlassModalHost` (come la griglia zona della Mappa)
 * di sospendere la propria visibilità mentre il viewer è attivo, preservando zona e detent al ritorno.
 */
val LocalViewerActive = compositionLocalOf { false }
