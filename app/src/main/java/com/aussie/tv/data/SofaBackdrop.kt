package com.aussie.tv.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tv.projectivy.plugin.wallpaperprovider.api.Event
import tv.projectivy.plugin.wallpaperprovider.api.IWallpaperProviderService
import tv.projectivy.plugin.wallpaperprovider.api.WallpaperType
import kotlin.math.max

/**
 * Movie and TV stills from Sofadrop (or any app serving the Projectivy wallpaper-
 * provider contract) as AUSSIE's backdrop: bind the provider, take its list of
 * content:// wallpapers, and rotate one onto the theme photograph every
 * [ROTATE_MS].
 *
 * Two properties of the contract make this cheap. The provider answers
 * getWallpapers without blocking (it regenerates in the background), and it marks
 * the generation it answered from as served, so the files AUSSIE is showing are
 * not deleted when it regenerates. The binder interface lives in
 * tv.projectivy.plugin.wallpaperprovider.api, copied from spocky's
 * projectivy-plugin-wallpaper-provider template (Apache-2.0).
 */
object SofaBackdrop {
    private const val TAG = "SofaBackdrop"
    private const val ACTION = "tv.projectivy.plugin.WALLPAPER_PROVIDER"
    private const val ROTATE_MS = 10 * 60_000L
    private const val REFRESH_MS = 30 * 60_000L
    private const val RETRY_MS = 60_000L
    private const val BIND_TIMEOUT_MS = 10_000L
    /** The backdrop fills a 4K panel: 1920 wide is the same crop for a quarter of the pixels. */
    private const val MAX_PX = 1920

    private val _current = MutableStateFlow<ImageBitmap?>(null)
    /** The backdrop in force, or null while the theme photograph stands in. */
    val current: StateFlow<ImageBitmap?> = _current

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    @Volatile private var service: IWallpaperProviderService? = null
    private var connection: ServiceConnection? = null
    @Volatile private var boundContext: Context? = null
    private var uris: List<String> = emptyList()
    private var cursor = 0
    private var lastRefreshAt = 0L

    fun start(context: Context) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        job = scope.launch { run(app) }
    }

    fun stop() {
        job?.cancel()
        job = null
        val conn = connection
        connection = null
        service = null
        if (conn != null) runCatching { boundContext?.unbindService(conn) }
        boundContext = null
        uris = emptyList()
        _current.value = null
    }

    private suspend fun run(context: Context) {
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            val svc = service ?: bind(context) ?: run { delay(RETRY_MS); continue }
            val now = System.currentTimeMillis()
            if (uris.isEmpty() || now - lastRefreshAt > REFRESH_MS) {
                refresh(svc)
                // No set yet (Sofadrop generates on first use): ask again shortly.
                if (uris.isEmpty()) { delay(RETRY_MS); continue }
            }
            showNext(context)
            delay(ROTATE_MS)
        }
    }

    /**
     * Binds the first installed provider offering [ACTION]. The connection is kept
     * for the object's lifetime: after a provider crash Android reconnects it and
     * fires onServiceConnected again, so a dead proxy only needs re-fetching.
     */
    private suspend fun bind(context: Context): IWallpaperProviderService? {
        if (connection == null) {
            val intent = context.packageManager.queryIntentServices(Intent(ACTION), 0)
                .firstOrNull()
                ?.let { Intent(ACTION).setPackage(it.serviceInfo.packageName) }
                ?: return null
            val conn = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                    service = IWallpaperProviderService.Stub.asInterface(binder)
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    service = null
                }
            }
            if (!context.bindService(intent, conn, Context.BIND_AUTO_CREATE)) return null
            connection = conn
            boundContext = context
        }
        return withTimeoutOrNull(BIND_TIMEOUT_MS) {
            while (service == null) delay(50)
            service
        }
    }

    /** The provider's whole set. An empty answer means "keep showing what you have". */
    private suspend fun refresh(svc: IWallpaperProviderService) {
        lastRefreshAt = System.currentTimeMillis()
        val list = try {
            withContext(Dispatchers.IO) { svc.getWallpapers(Event.TimeElapsed) }
        } catch (e: RemoteException) {
            Log.w(TAG, "provider gone", e)
            service = null
            return
        } catch (e: Exception) {
            Log.w(TAG, "getWallpapers failed", e)
            return
        }
        val fresh = list.orEmpty()
            .filter { it.type == WallpaperType.IMAGE && it.uri.startsWith("content://") }
            .map { it.uri }
        if (fresh.isNotEmpty()) {
            uris = fresh
            cursor = 0
        }
    }

    /**
     * The next wallpaper onto the backdrop. A set whose files are gone (Sofadrop
     * only keeps the generation it is serving) drops those URIs, and an entirely
     * dead set is re-asked for on the next round.
     */
    private suspend fun showNext(context: Context) {
        val candidates = uris
        repeat(candidates.size) {
            val uri = candidates[cursor++ % candidates.size]
            val bitmap = decode(context, uri)
            if (bitmap != null) {
                _current.value = bitmap
                return
            }
            uris = uris.filterNot { it == uri }
        }
        uris = emptyList()
    }

    /** Subsampled decode, capped at [MAX_PX]: the same ladder the theme art path uses. */
    private suspend fun decode(context: Context, uri: String): ImageBitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                val bytes = context.contentResolver.openInputStream(Uri.parse(uri))
                    ?.use { it.readBytes() } ?: return@runCatching null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= MAX_PX ||
                    bounds.outHeight / (sample * 2) >= MAX_PX
                ) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    ?: return@runCatching null
                val largest = max(raw.width, raw.height)
                if (largest > MAX_PX) {
                    val ratio = MAX_PX.toFloat() / largest
                    Bitmap.createScaledBitmap(
                        raw,
                        max(1, (raw.width * ratio).toInt()),
                        max(1, (raw.height * ratio).toInt()),
                        true,
                    ).also { if (it !== raw) raw.recycle() }
                } else {
                    raw
                }
            }.getOrNull()?.asImageBitmap()
        }
}
