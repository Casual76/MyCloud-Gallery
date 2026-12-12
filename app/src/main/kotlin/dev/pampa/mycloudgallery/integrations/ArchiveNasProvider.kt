package dev.pampa.mycloudgallery.integrations

import android.content.ContentProvider
import android.content.ContentProviderOperation
import android.content.ContentProviderResult
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import dev.pampa.mycloudgallery.MyCloudGalleryApp
import dev.pampa.mycloudgallery.core.family.onboarding.StoreState
import dev.pampa.mycloudgallery.core.nas.contract.NasAccount
import dev.pampa.mycloudgallery.core.network.contract.NasAddress
import dev.pampa.mycloudgallery.core.trust.TrustViolation
import dev.pampa.mycloudgallery.core.trust.codec.TextRules
import dev.pampa.mycloudgallery.core.trust.registry.ShareNames
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryGate
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking

private const val GALLERY = "dev.pampa.mycloudgallery"
private const val ARCHIVE = "dev.pampa.archive"
private val columns = arrayOf("server_name", "address", "share", "username")

class ArchiveNasProvider internal constructor(
  private val source: (Context) -> ArchiveNasSource?,
) : ContentProvider() {
  constructor() : this({ (it.applicationContext as? MyCloudGalleryApp)?.archiveNas })

  override fun onCreate() = true

  @Suppress("DEPRECATION")
  private fun authorized(context: Context): Boolean {
    val client = when (context.packageName) {
      GALLERY -> ARCHIVE
      "$GALLERY.debug" -> "$ARCHIVE.debug"
      else -> return false
    }
    val uid = Binder.getCallingUid()
    if (UserHandle.getUserHandleForUid(uid) != Process.myUserHandle() || uid == Process.myUid()) return false
    if (callingPackage != client) return false
    val manager = context.packageManager
    if (manager.getPackagesForUid(uid)?.singleOrNull() != client) return false
    if (manager.checkPermission("${context.packageName}.permission.READ_NAS_CONFIGURATION", client) != PackageManager.PERMISSION_GRANTED) return false
    val caller = manager.getPackageInfo(client, PackageManager.GET_SIGNING_CERTIFICATES)
    if (caller.applicationInfo?.uid != uid || caller.sharedUserId != null) return false
    val own = manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
    val signer = own.signingInfo?.apkContentsSigners?.singleOrNull() ?: return false
    return caller.signingInfo?.apkContentsSigners?.singleOrNull() == signer
  }

  private fun read(uri: Uri, projection: Array<out String>?, filtered: Boolean, signal: CancellationSignal?): Cursor? {
    val host = context ?: return null
    val allowed = try {
      authorized(host)
    } catch (_: Exception) {
      false
    }
    if (!allowed) throw SecurityException("Accesso non consentito")
    require(uri.toString() == "content://${host.packageName}.archive.nas/v1/shares")
    require(!filtered && (projection == null || columns.contentEquals(projection)))
    signal?.throwIfCanceled()
    return source(host)?.query(signal)
  }

  override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? =
    query(uri, projection, selection, selectionArgs, sortOrder, null)

  override fun query(
    uri: Uri,
    projection: Array<out String>?,
    selection: String?,
    selectionArgs: Array<out String>?,
    sortOrder: String?,
    cancellationSignal: CancellationSignal?,
  ): Cursor? = read(uri, projection, selection != null || selectionArgs != null || sortOrder != null, cancellationSignal)

  override fun query(uri: Uri, projection: Array<out String>?, queryArgs: Bundle?, cancellationSignal: CancellationSignal?): Cursor? =
    read(uri, projection, queryArgs?.isEmpty == false, cancellationSignal)

  override fun getType(uri: Uri): String? = null
  override fun insert(uri: Uri, values: ContentValues?): Uri = throw UnsupportedOperationException()
  override fun bulkInsert(uri: Uri, values: Array<out ContentValues>): Int = throw UnsupportedOperationException()
  override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
  override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
  override fun applyBatch(operations: ArrayList<ContentProviderOperation>): Array<ContentProviderResult> = throw UnsupportedOperationException()
  override fun call(method: String, arg: String?, extras: Bundle?): Bundle = throw UnsupportedOperationException()
}

internal class ArchiveNasSource(
  private val gate: EntryGate,
  private val accounts: StateFlow<NasAccount?>,
  private val profiles: StateFlow<StoreState>,
) {
  @Volatile private var closed = false

  fun close() {
    closed = true
  }

  fun query(signal: CancellationSignal?): Cursor? {
    if (closed) return null
    val access = when (val current = gate.decide()) {
      EntryDecision.LOADING -> {
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        runBlocking { gate.decideAfterLoading(timeoutMs = 2_000L) }
      }
      else -> current
    }
    if (access != EntryDecision.ALLOWED || closed) return null
    val state = profiles.value as? StoreState.Ready ?: return null
    val profile = state.snapshot
    if (!profile.finished) return null
    val account = accounts.value ?: return null
    val nas = profile.nas ?: return null
    val user = profile.nasUser ?: return null
    if (nas.guid.isBlank() || !nas.guid.equals(account.pinnedGuid, ignoreCase = true) ||
      !TextRules.sameAccount(user, account.user)) return null
    val address = account.address
    val name = address.name?.takeIf { value -> value.all { it.isLetterOrDigit() || it in " ._-" } }
    val shares = try {
      TextRules.nasAccount(account.user)
      val personal = profile.privateShare?.let(ShareNames::check)
      val common = profile.commonShare?.let(ShareNames::check)
      listOfNotNull(personal, common?.takeUnless { it.equals(personal, ignoreCase = true) })
    } catch (_: TrustViolation) {
      return null
    }
    signal?.throwIfCanceled()
    if (gate.decide() != EntryDecision.ALLOWED || closed || profiles.value !== state || accounts.value !== account) return null
    return MatrixCursor(columns.copyOf(), shares.size).apply {
      if (address.port == NasAddress.DEFAULT_PORT) {
        for (share in shares) addRow(arrayOf(name, address.ip, share, account.user))
      }
    }
  }
}
