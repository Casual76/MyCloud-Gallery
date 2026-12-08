package dev.pampa.mycloudgallery.ai.bridge

import dev.pampa.mycloudgallery.core.model.MediaId
import java.util.Locale

// L'INDIRIZZO DI UN MEDIA (Fase 5B R35, deep link protetto). `mycloudgallery://media/<uuid>` e' **l'unico** indirizzo che l'app accetta da fuori:
// lo usano i risultati di «Cerca in Pampa», le risposte di Aria e la pagina mandata a PampAI. Porta un id e basta; la `MainActivity` lo legge
// mentre butta via l'intent ([MainActivity.entryOf]) e lo trasforma in un evento interno (`OpenMediaLinkRequests`) che si serve **dopo** il
// blocco dell'app, solo dalla finestra principale, e solo se il media e' visibile adesso e non nascosto (`MediaLinkEffect`).

/**
 * Il parser **rigoroso** di `mycloudgallery://media/<uuid>`. Si legge il testo dell'URI cosi' com'e' (`Intent.dataString`), senza il parser
 * di Android, che accetta e normalizza troppo: schema e host in minuscolo, **un solo** segmento di percorso che e' un UUID canonico (8-4-4-4-12
 * cifre esadecimali, maiuscole ammesse e normalizzate), e nient'altro. Niente utente, porta, query, frammento, percorsi a piu' livelli, barra
 * finale, codifica percentuale, spazi o caratteri di controllo: un indirizzo che non e' esattamente questo non porta nessun media.
 */
object MediaLinkUri {
  const val SCHEME: String = "mycloudgallery"
  const val HOST: String = "media"

  /** L'inizio di ogni indirizzo di un media. */
  const val PREFIX: String = "$SCHEME://$HOST/"

  /** Un UUID nella forma canonica, cifre in qualunque maiuscolo (si normalizza in minuscolo). */
  private val Uuid = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

  /** Il testo massimo che si guarda: l'indirizzo e' lungo 59 caratteri; oltre e' certamente altro. */
  private const val MaxChars: Int = 128

  /** L'indirizzo di [id]. */
  fun of(id: MediaId): String = PREFIX + id.value

  /** Il media di [raw], se [raw] e' **esattamente** `mycloudgallery://media/<uuid>`; altrimenti null. */
  fun parse(raw: String?): MediaId? {
    if (raw == null || raw.length > MaxChars || !raw.startsWith(PREFIX)) return null
    return parseId(raw.substring(PREFIX.length))
  }

  /**
   * Il media di [raw] se e' un UUID canonico (8-4-4-4-12, maiuscole ammesse e normalizzate in minuscolo), senza spazi ne' altro; null
   * altrimenti. Serve ai tool del ponte (`mediaId`), che accettano anche l'indirizzo intero ([parseIdOrLink]).
   */
  fun parseId(raw: String?): MediaId? {
    if (raw == null || !Uuid.matches(raw)) return null
    return MediaId(raw.lowercase(Locale.ROOT))
  }

  /** Come [parseId], ma accetta anche l'indirizzo intero (`mycloudgallery://media/<uuid>`): un modello a volte passa il link che ha letto. */
  fun parseIdOrLink(raw: String?): MediaId? {
    val text = raw?.trim() ?: return null
    return if (text.startsWith(PREFIX)) parse(text) else parseId(text)
  }
}
