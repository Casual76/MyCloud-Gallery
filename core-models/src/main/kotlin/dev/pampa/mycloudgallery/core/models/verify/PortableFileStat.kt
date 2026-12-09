package dev.pampa.mycloudgallery.core.models.verify

import dev.pampa.mycloudgallery.core.models.contract.FileStat
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.lang.reflect.Method
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime

/**
 * Lo `stat` portabile di un file per il registro dei timbri ([VerifiedStamps]) dove non c'e' un `fstat` del descrittore (la JVM dei test, un
 * lettore di `stat` non dato): `java.nio`, vista `unix` (dispositivo, inode, dimensione, `ctime`, `mtime`) dove c'e' (Linux, macOS, Android),
 * altrimenti gli attributi di base (dimensione, `mtime` al posto della `ctime`, la data di creazione al posto del dispositivo e la chiave del
 * file, `fileKey()`, al posto dell'inode). Null se non si legge: allora si verifica per intero, come sempre. Mai sul percorso al posto del
 * descrittore quando un `fstat` c'e': il percorso si legge DOPO aver aperto il descrittore, e il timbro e' solo una scorciatoia per saltare la
 * rilettura, mai un permesso in piu'.
 */
internal object PortableFileStat {

  fun read(file: File): FileStat? = try {
    val path = file.toPath()
    val unix = try {
      Files.readAttributes(path, "unix:dev,ino,size,ctime,lastModifiedTime", LinkOption.NOFOLLOW_LINKS)
    } catch (_: UnsupportedOperationException) {
      null
    } catch (_: IllegalArgumentException) {
      null
    }
    if (unix != null) {
      val ctime = unix["ctime"] as FileTime
      val mtime = unix["lastModifiedTime"] as FileTime
      FileStat(
        device = (unix["dev"] as Number).toLong(),
        inode = (unix["ino"] as Number).toLong(),
        size = (unix["size"] as Number).toLong(),
        ctimeSeconds = ctime.seconds(),
        ctimeNanos = ctime.nanos(),
        mtimeSeconds = mtime.seconds(),
        mtimeNanos = mtime.nanos(),
      )
    } else {
      val basic = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
      val mtime = basic.lastModifiedTime()
      val created = basic.creationTime()
      FileStat(
        device = created.seconds() * 1_000_000_000L + created.nanos(),
        inode = basic.fileKey()?.hashCode()?.toLong() ?: 0L,
        size = basic.size(),
        ctimeSeconds = mtime.seconds(),
        ctimeNanos = mtime.nanos(),
        mtimeSeconds = mtime.seconds(),
        mtimeNanos = mtime.nanos(),
      )
    }
  } catch (_: IOException) {
    null
  } catch (_: RuntimeException) {
    null
  }

  private fun FileTime.seconds(): Long = toInstant().epochSecond

  private fun FileTime.nanos(): Long = toInstant().nano.toLong()
}

/**
 * Cantiere 5B: dopo la lettura completa di un modello (SHA-256 di 157-370 MiB) le sue pagine restano nella cache del kernel e, su un telefono
 * da 3-4 GB, spingono fuori quelle dell'app e degli altri processi. `posix_fadvise(POSIX_FADV_DONTNEED)` dice al kernel che non servono piu'.
 *
 * **Al meglio, e solo dove la piattaforma lo espone**: l'SDK pubblico di Android (fino ad `android-36`) **non** ha `Os.posix_fadvise` (c'e'
 * solo `posix_fallocate`), quindi lo si cerca per riflessione su `android.system.Os` (mai su API nascoste di `libcore`): dove non c'e' (oggi,
 * la JVM dei test) la ricerca fallisce una volta sola e la chiamata non fa niente. Un errore della chiamata (`ErrnoException`, descrittore non
 * adatto) non cambia niente. Il risparmio vero sulla cache delle pagine viene dal timbro ([VerifiedStamps]): il modello non si rilegge piu' a
 * ogni apertura.
 */
internal object PageCacheAdvice {

  /** `POSIX_FADV_DONTNEED` di Linux (lo stesso su tutte le architetture di Android), se `OsConstants` non lo dice. */
  private const val LINUX_FADV_DONTNEED: Int = 4

  private val fadvise: Method? by lazy(LazyThreadSafetyMode.PUBLICATION) {
    try {
      Class.forName("android.system.Os").getMethod(
        "posix_fadvise", FileDescriptor::class.java, Long::class.javaPrimitiveType, Long::class.javaPrimitiveType, Int::class.javaPrimitiveType,
      )
    } catch (_: ReflectiveOperationException) {
      null
    } catch (_: LinkageError) {
      null
    } catch (_: RuntimeException) {
      null
    }
  }

  private val dontNeed: Int by lazy(LazyThreadSafetyMode.PUBLICATION) {
    try {
      Class.forName("android.system.OsConstants").getField("POSIX_FADV_DONTNEED").getInt(null)
    } catch (_: ReflectiveOperationException) {
      LINUX_FADV_DONTNEED
    } catch (_: LinkageError) {
      LINUX_FADV_DONTNEED
    } catch (_: RuntimeException) {
      LINUX_FADV_DONTNEED
    }
  }

  /** Vero se questa piattaforma espone `posix_fadvise` (per la Diagnostica e i test). */
  val available: Boolean get() = fadvise != null

  fun drop(descriptor: FileDescriptor) {
    val method = fadvise ?: return
    if (!descriptor.valid()) return
    try {
      method.invoke(null, descriptor, 0L, 0L, dontNeed)
    } catch (_: ReflectiveOperationException) {
      // InvocationTargetException (ErrnoException del sistema) o accesso negato: solo un consiglio, niente di grave.
    } catch (_: RuntimeException) {
      // Argomenti rifiutati: idem.
    } catch (_: LinkageError) {
      // Idem.
    }
  }
}
