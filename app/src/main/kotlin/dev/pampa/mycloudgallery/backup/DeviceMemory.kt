package dev.pampa.mycloudgallery.backup

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import dev.pampa.mycloudgallery.core.backup.upload.MemoryBudget
import dev.pampa.mycloudgallery.core.common.log.GalleryLog

/**
 * **C4 (audit 1, cantiere 3)**: la memoria del telefono vista dal backup. Sui telefoni da 3-4 GB il motore teneva fino a 64 MiB per file (video 4K
 * brevi compresi) e non li lasciava mai: il processo moriva per memoria a ogni giro. Qui la RAM del telefono (`ActivityManager.MemoryInfo.totalMem`,
 * `isLowRamDevice`) decide quanta memoria un file puo' occupare ([MemoryBudget]: 0 fino a 4 GiB), e `onTrimMemory` la fa lasciare subito.
 */
internal object DeviceMemory {

  private const val TAG = "BackupMemory"

  /**
   * `ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW` (10): da qui in su (memoria scarsa con l'app viva, app in background, in fondo alla lista) il
   * motore lascia i byte tenuti fra un passo e l'altro.
   */
  const val TRIM_LEVEL: Int = 10

  /** I byte che un file del telefono puo' occupare in memoria su questo telefono; 0 se la RAM non si legge (mai un errore). */
  fun inMemoryMaxBytes(context: Context): Long {
    return try {
      val manager = context.getSystemService(ActivityManager::class.java) ?: return 0L
      val info = ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
      val bytes = MemoryBudget.inMemoryMaxBytes(info.totalMem, manager.isLowRamDevice)
      GalleryLog.d(TAG) { "memoria per un file del backup: ${bytes shr 20} MiB (RAM ${info.totalMem shr 20} MiB)" }
      bytes
    } catch (_: RuntimeException) {
      0L
    }
  }

  /** `onTrimMemory` (da [TRIM_LEVEL]) e `onLowMemory`: [trim] lascia la memoria. Leggero: gira sul thread principale. */
  fun trimCallbacks(trim: () -> Unit): ComponentCallbacks2 = object : ComponentCallbacks2 {
    override fun onTrimMemory(level: Int) {
      if (level >= TRIM_LEVEL) trim()
    }

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    override fun onLowMemory() = trim()
  }
}
