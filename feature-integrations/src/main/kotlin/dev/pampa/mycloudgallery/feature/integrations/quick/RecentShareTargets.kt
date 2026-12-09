package dev.pampa.mycloudgallery.feature.integrations.quick

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.content.ContextCompat
import dev.pampa.mycloudgallery.core.common.files.StateFiles
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// Cantiere 7 (Wave 2D): l'invio rapido a un tocco verso le ultime app scelte ("Invia a WhatsApp"), **senza componenti nuovi nel manifest e senza `<queries>`**
// (`verify-release-manifest` ammette solo `com.wireguard.android`). Come si fa, in modo conforme ad Android 11+:
//  - l'app scelta la dice **il sistema**: la scelta dell'app di "Condividi" parte con `Intent.createChooser(…, IntentSender)` e il sistema, quando l'utente
//    tocca un'app, manda a quel `IntentSender` il componente scelto (`Intent.EXTRA_CHOSEN_COMPONENT`). L'`IntentSender` e' un `PendingIntent` di broadcast
//    **esplicito sul nostro pacchetto** ricevuto da un ricevitore **registrato a runtime e non esportato** ([ShareTargetTracker]): nessun `<receiver>` nel
//    manifest, e nessun'altra app puo' scriverci;
//  - si ricorda solo il componente che **l'utente ha scelto** (pacchetto e classe), al piu' [RecentShareTargets.MAX], in `noBackupFilesDir` (fuori dal backup di
//    Android), mai nei log; un'app disinstallata si dimentica al primo invio che non parte;
//  - l'invio rapido e' un intento **esplicito** su quel componente: avviare un'activity con un intento esplicito non richiede di vedere il pacchetto
//    (la visibilita' dei pacchetti limita le interrogazioni, non gli avvii). Nome e icona si leggono dal `PackageManager` **solo se** il pacchetto e'
//    visibile; se non lo e', la scorciatoia non si mostra (mai un tasto senza nome).

/** Un'app scelta dall'utente per condividere. Dato dell'utente (dice con chi condivide): mai nei log ([toString] non lo scrive). */
class ShareTarget(val packageName: String, val className: String) {
  val component: ComponentName get() = ComponentName(packageName, className)

  override fun equals(other: Any?): Boolean = other is ShareTarget && other.packageName == packageName && other.className == className

  override fun hashCode(): Int = packageName.hashCode() * 31 + className.hashCode()

  override fun toString(): String = "ShareTarget"

  /** La forma salvata, una riga. */
  internal fun encode(): String = "$packageName/$className"

  companion object {
    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    private val CLASS = Regex("^[A-Za-z0-9_.$]{1,255}$")

    /** Un componente ben formato, o null (una riga rovinata, un componente inventato). */
    fun of(packageName: String?, className: String?): ShareTarget? {
      if (packageName == null || className == null) return null
      if (packageName.length > 255 || !PACKAGE.matches(packageName) || !CLASS.matches(className)) return null
      return ShareTarget(packageName, className)
    }

    internal fun decode(line: String): ShareTarget? = of(line.substringBefore('/', ""), line.substringAfter('/', ""))
  }
}

/** Dove si ricordano le ultime app scelte. */
interface ShareTargetStore {
  fun read(): List<ShareTarget>

  fun write(targets: List<ShareTarget>)
}

/** In memoria (i test, le varianti senza archivio). */
class InMemoryShareTargetStore : ShareTargetStore {
  @Volatile private var saved: List<ShareTarget> = emptyList()

  override fun read(): List<ShareTarget> = saved

  override fun write(targets: List<ShareTarget>) {
    saved = targets.toList()
  }
}

/** Su file ([file], di norma `noBackupFilesDir/integrations/share-targets`): una riga per app. Un errore non esce mai (si ricorda in memoria). */
class FileShareTargetStore(private val file: File) : ShareTargetStore {
  override fun read(): List<ShareTarget> = try {
    if (!file.isFile || file.length() > MAX_FILE_BYTES) {
      emptyList()
    } else {
      StateFiles.readBytes(file)?.toString(Charsets.UTF_8)?.lines()?.mapNotNull(ShareTarget::decode).orEmpty()
    }
  } catch (_: IOException) {
    emptyList()
  } catch (_: SecurityException) {
    emptyList()
  }

  override fun write(targets: List<ShareTarget>) {
    try {
      StateFiles.writeBytes(file, targets.joinToString("\n") { it.encode() }.toByteArray(Charsets.UTF_8))
    } catch (_: IOException) {
      // Resta in memoria.
    } catch (_: SecurityException) {
      // idem
    }
  }

  private companion object {
    const val MAX_FILE_BYTES = 16L * 1024
  }
}

/** Le ultime app scelte dall'utente per condividere, dalla piu' recente. Mai la nostra. */
class RecentShareTargets(private val store: ShareTargetStore, private val ownPackage: String, private val max: Int = MAX) {

  private val flow = MutableStateFlow<List<ShareTarget>?>(null)

  /** Le app di adesso (si leggono dall'archivio alla prima richiesta, mai all'avvio del processo). */
  val targets: StateFlow<List<ShareTarget>?> = flow.asStateFlow()

  @Synchronized
  fun recent(): List<ShareTarget> = flow.value ?: store.read().filter { it.packageName != ownPackage }.distinct().take(max).also { flow.value = it }

  /** L'utente ha scelto [target]: in testa. */
  @Synchronized
  fun record(target: ShareTarget) {
    if (target.packageName == ownPackage) return
    val next = (listOf(target) + recent().filter { it != target }).take(max)
    flow.value = next
    store.write(next)
  }

  /** [target] non parte piu' (disinstallata, disattivata): si dimentica. */
  @Synchronized
  fun forget(target: ShareTarget) {
    val next = recent().filter { it != target }
    flow.value = next
    store.write(next)
  }

  /** Dimentica tutto (azzeramento dell'app). */
  @Synchronized
  fun clear() {
    flow.value = emptyList()
    store.write(emptyList())
  }

  companion object {
    const val MAX: Int = 4
  }
}

/** La scelta dell'app con il ritorno del componente scelto ([ShareTargetTracker]). */
object ShareChooser {
  /** L'azione (fissa, del nostro pacchetto) del ritorno: la riceve solo il ricevitore non esportato registrato a runtime. */
  const val ACTION_CHOSEN: String = "dev.pampa.mycloudgallery.integrations.action.SHARE_TARGET_CHOSEN"

  private const val REQUEST_CODE = 0x7C07

  /**
   * La scelta dell'app per [target] con il titolo [title]: quando l'utente tocca un'app, il sistema la comunica al nostro ricevitore. Il `PendingIntent` e'
   * mutabile (il sistema ci aggiunge il componente scelto) ma **esplicito sul nostro pacchetto**: Android 14+ lo ammette, e nessun'altra app lo riceve.
   */
  fun chooser(context: Context, target: Intent, title: CharSequence?): Intent {
    val callback = Intent(ACTION_CHOSEN).setPackage(context.packageName)
    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
    val pending = PendingIntent.getBroadcast(context, REQUEST_CODE, callback, flags)
    return Intent.createChooser(target, title, pending.intentSender)
  }
}

/** Il ricevitore (registrato a runtime, non esportato) del componente scelto nella scelta dell'app. Uno per processo (`:app`). */
class ShareTargetTracker(private val context: Context, private val targets: RecentShareTargets) {

  private val receiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
      if (intent.action != ShareChooser.ACTION_CHOSEN) return
      chosenOf(intent)?.let(targets::record)
    }
  }

  @Volatile private var attached = false

  fun attach() {
    if (attached) return
    attached = true
    ContextCompat.registerReceiver(context.applicationContext, receiver, IntentFilter(ShareChooser.ACTION_CHOSEN), ContextCompat.RECEIVER_NOT_EXPORTED)
  }

  fun detach() {
    if (!attached) return
    attached = false
    runCatching { context.applicationContext.unregisterReceiver(receiver) }
  }

  companion object {
    /** Il componente scelto da un ritorno della scelta dell'app, o null (un intento rovinato o senza componente). */
    fun chosenOf(intent: Intent): ShareTarget? {
      val component = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          intent.getParcelableExtra(Intent.EXTRA_CHOSEN_COMPONENT, ComponentName::class.java)
        } else {
          @Suppress("DEPRECATION")
          intent.getParcelableExtra(Intent.EXTRA_CHOSEN_COMPONENT)
        }
      } catch (_: RuntimeException) {
        null
      } ?: return null
      return ShareTarget.of(component.packageName, component.className)
    }
  }
}
