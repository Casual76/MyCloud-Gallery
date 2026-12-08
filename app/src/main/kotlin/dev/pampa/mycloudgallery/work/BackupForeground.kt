package dev.pampa.mycloudgallery.work

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import dev.pampa.mycloudgallery.backup.BackupGraph
import dev.pampa.mycloudgallery.core.backup.contract.StopBy
import dev.pampa.mycloudgallery.core.common.log.GalleryLog
import dev.pampa.mycloudgallery.notify.AppNotifications
import dev.pampa.mycloudgallery.notify.BackupNotification
import dev.pampa.mycloudgallery.notify.BackupProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * **C1 (audit 1, cantiere 3)**: i lavori del backup su WorkManager come **servizio in primo piano** (`FOREGROUND_SERVICE_TYPE_DATA_SYNC`, Android
 * 10+), dove Android lo concede: il lavoro dell'utente senza UIDT (Android 10-13, [UserBackupWorker]) e i video grandi anche su Android 14+
 * ([VideoBackupWorker]). La notifica e' quella del backup ([BackupNotification]): solo numeri ("12 di 340"), mai nomi di file, con "Ferma".
 *
 * Il servizio in primo piano di WorkManager (`SystemForegroundService`) deve dichiarare nel manifest `android:foregroundServiceType="dataSync"`, e
 * l'app i permessi `FOREGROUND_SERVICE` e `FOREGROUND_SERVICE_DATA_SYNC` (Android 14+): finche' non c'e' il tipo nel manifest la notifica si mostra
 * senza tipo prima di Android 14 e, da Android 14, la promozione non si tenta (Android la rifiuterebbe con un'eccezione). In ogni caso il lavoro
 * continua nei suoi 9 minuti e il lavoro dopo riprende dal diario: la promozione aiuta, non serve alla sicurezza.
 */
internal object BackupForeground {

  private const val TAG = "BackupForeground"

  /** Il servizio in primo piano di WorkManager, per nome (la classe e' interna alla libreria). */
  private const val SYSTEM_FOREGROUND_SERVICE = "androidx.work.impl.foreground.SystemForegroundService"

  /** La notifica di un lavoro del backup come servizio in primo piano: `dataSync` se il servizio lo dichiara. Solo numeri. */
  fun info(context: Context, progress: BackupProgress): ForegroundInfo {
    val notification = BackupNotification.build(context, progress)
    return if (declaresDataSync(context)) {
      ForegroundInfo(AppNotifications.ID_BACKUP, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    } else {
      ForegroundInfo(AppNotifications.ID_BACKUP, notification)
    }
  }

  /**
   * Chiede ad Android di tenere [worker] come servizio in primo piano. Vero se e' andata; falso (mai un'eccezione) se Android non lo concede: in
   * background da Android 12 (`ForegroundServiceStartNotAllowedException`), il tipo non dichiarato, le notifiche spente.
   */
  suspend fun promote(worker: CoroutineWorker, context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !declaresDataSync(context)) {
      GalleryLog.d(TAG) { "primo piano non tentato: il servizio non dichiara dataSync" }
      return false
    }
    return try {
      worker.setForeground(info(context, BackupProgress.NONE))
      true
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      GalleryLog.d(TAG) { "primo piano non concesso (${e.javaClass.simpleName}): il lavoro continua nei suoi 9 minuti" }
      false
    }
  }

  /** Il servizio in primo piano di WorkManager dichiara il tipo `dataSync` nel manifest dell'app. */
  fun declaresDataSync(context: Context): Boolean = try {
    val component = ComponentName(context.packageName, SYSTEM_FOREGROUND_SERVICE)
    val manager = context.packageManager
    val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      manager.getServiceInfo(component, PackageManager.ComponentInfoFlags.of(0L))
    } else {
      @Suppress("DEPRECATION")
      manager.getServiceInfo(component, 0)
    }
    info.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC != 0
  } catch (_: PackageManager.NameNotFoundException) {
    false
  } catch (_: RuntimeException) {
    false
  }

  /**
   * Mentre gira il lavoro dell'utente su WorkManager: la notifica segue lo stato del backup (solo numeri) e "Ferma" della notifica ferma il giro
   * (la pausa R4, come per il lavoro di `JobScheduler`: un ricevitore **non esportato**, vivo solo mentre il lavoro gira). Alla fine la notifica si
   * toglie (quella del servizio in primo piano la toglie WorkManager).
   */
  suspend fun <T> whileRunning(context: Context, backup: BackupGraph, block: suspend () -> T): T = coroutineScope {
    val app = context.applicationContext ?: context
    val manager = NotificationManagerCompat.from(app)
    val receiver = object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BackupNotification.stopAction(context)) return
        try {
          manager.notify(AppNotifications.ID_BACKUP, BackupNotification.build(context, BackupProgress.NONE, stopping = true))
        } catch (_: SecurityException) {
          // Senza permesso delle notifiche non c'era nemmeno il tasto.
        }
        backup.requestStop(StopBy.USER)
      }
    }
    val registered = try {
      ContextCompat.registerReceiver(app, receiver, IntentFilter(BackupNotification.stopAction(app)), ContextCompat.RECEIVER_NOT_EXPORTED)
      true
    } catch (_: RuntimeException) {
      false
    }
    val notifier = launch {
      backup.status.map { BackupProgress.of(it) }.distinctUntilChanged().collect { progress ->
        if (!progress.running || !manager.areNotificationsEnabled()) return@collect
        try {
          manager.notify(AppNotifications.ID_BACKUP, BackupNotification.build(app, progress))
        } catch (_: SecurityException) {
          GalleryLog.w(TAG) { "notifica del backup non consentita" }
        }
      }
    }
    try {
      block()
    } finally {
      notifier.cancel()
      if (registered) runCatching { app.unregisterReceiver(receiver) }
      manager.cancel(AppNotifications.ID_BACKUP)
    }
  }
}
