package dev.pampa.mycloudgallery.feature.backup.free

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

// Cantiere 4 (decisione A3 di Alessio, stile Google Foto; docs/decisioni.md D19 e D29 aggiornate, docs/sicurezza.md 4-bis): "GESTIONE DEI CONTENUTI
// MULTIMEDIALI" (`MANAGE_MEDIA`, Android 12+), un accesso speciale **facoltativo**. Non da' accesso a nessun file in piu' e non cambia niente nei
// flussi dell'app: le rimozioni dal telefono passano **sempre** da `createTrashRequest`/`createDeleteRequest` (lotti ricontrollati da "Libera
// spazio", cestino del viewer). Quando l'utente lo concede, Android approva quelle richieste **senza mostrare il dialogo di conferma**: niente piu'
// doppio prompt (foglio dell'app + dialogo di sistema). Senza, tutto resta com'era, con il dialogo di sistema.
//
// Mai chiesto da solo: la pagina "Libera spazio" offre "Attiva" con un tocco, che apre le Impostazioni di sistema (`ACTION_REQUEST_MANAGE_MEDIA`
// con `package:<app>`). Lo stato si rilegge a ogni ritorno nella pagina (l'utente puo' toglierlo quando vuole).

/** Come Android toglie dal telefono, adesso. */
enum class PhoneRemovalPrompt {
  /** Con il dialogo di conferma di sistema (`createTrashRequest`/`createDeleteRequest`): il comportamento di sempre. */
  SYSTEM_DIALOG,

  /** "Gestione dei contenuti multimediali" concessa: Android approva la richiesta da solo, nessun dialogo. */
  NONE,
}

/**
 * Lo stato di `MANAGE_MEDIA` e l'`Intent` per attivarlo. Logica pura, provata nei test: [sdkInt] la versione di Android, [canManage] la risposta
 * di `MediaStore.canManageMedia` (chiesta solo da Android 12 in su), [packageName] il pacchetto dell'app.
 */
class ManageMediaAccess(
  private val sdkInt: Int,
  private val canManage: () -> Boolean,
  private val packageName: String,
) {

  /** Android 12 o piu': l'accesso speciale esiste. */
  val supported: Boolean get() = sdkInt >= MIN_SDK

  /** Concesso dall'utente: i dialoghi di conferma di sistema delle rimozioni non compaiono. */
  val granted: Boolean get() = supported && canManage()

  /** Si puo' offrire "Attiva" (Android 12+ e non ancora concesso). Sotto Android 12 non si offre niente. */
  val canOffer: Boolean get() = supported && !granted

  /** Come si toglie dal telefono adesso: con il dialogo di sistema, o senza (concesso). */
  val prompt: PhoneRemovalPrompt get() = if (granted) PhoneRemovalPrompt.NONE else PhoneRemovalPrompt.SYSTEM_DIALOG

  /**
   * L'`Intent` delle Impostazioni di sistema che apre la scheda "Gestione dei contenuti multimediali" di questa app, o null se non serve (gia'
   * concesso) o non esiste (sotto Android 12): in quel caso si resta, identici, con il dialogo di sistema.
   */
  fun requestIntent(): Intent? = if (!canOffer) null else Intent(ACTION_REQUEST_MANAGE_MEDIA, Uri.parse("package:$packageName"))

  override fun toString(): String = "ManageMediaAccess(sdk=$sdkInt)"

  companion object {
    /** Android 12 (API 31): da qui esiste `MANAGE_MEDIA`. */
    const val MIN_SDK: Int = 31

    /** `Settings.ACTION_REQUEST_MANAGE_MEDIA` (API 31), scritto per esteso: la costante non esiste sotto Android 12. */
    const val ACTION_REQUEST_MANAGE_MEDIA: String = "android.settings.REQUEST_MANAGE_MEDIA"

    /** Lo stato di questo telefono. */
    fun of(context: Context): ManageMediaAccess {
      val app = context.applicationContext ?: context
      return ManageMediaAccess(Build.VERSION.SDK_INT, { canManageMedia(app) }, app.packageName)
    }

    private fun canManageMedia(context: Context): Boolean =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaStore.canManageMedia(context) else false
  }
}
