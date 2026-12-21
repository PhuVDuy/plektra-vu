package rocks.pkb.plektra.stickers

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import rocks.pkb.plektra.stickers.BackgroundRemoval.Problem

/**
 * Removes the background of a photo with ML Kit's subject segmentation, on the device: the photo
 * never leaves it. The model comes through Google Play services; it is downloaded the first time
 * it is needed, which takes a network connection once.
 */
internal object BackgroundRemover {
    private const val DOWNLOAD_TIMEOUT_MS = 120_000L

    suspend fun remove(context: Context, photo: Bitmap, onDownloading: () -> Unit): BackgroundRemoval {
        val availability = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
        if (availability != ConnectionResult.SUCCESS) return BackgroundRemoval.Failed(Problem.NO_PLAY_SERVICES)

        val segmenter = SubjectSegmentation.getClient(
            SubjectSegmenterOptions.Builder().enableForegroundBitmap().build()
        )
        return try {
            if (!ensureModel(context, segmenter, onDownloading)) {
                BackgroundRemoval.Failed(Problem.MODEL_NOT_DOWNLOADED)
            } else {
                val result = segmenter.process(InputImage.fromBitmap(photo, 0)).await()
                result.foregroundBitmap?.let { BackgroundRemoval.Done(it) }
                    ?: BackgroundRemoval.Failed(Problem.NO_SUBJECT)
            }
        } catch (e: Exception) {
            Log.w(StickerSender.TAG, "Background removal failed", e)
            val unavailable = (e as? com.google.mlkit.common.MlKitException)?.errorCode ==
                com.google.mlkit.common.MlKitException.UNAVAILABLE
            BackgroundRemoval.Failed(if (unavailable) Problem.MODEL_NOT_DOWNLOADED else Problem.ERROR, e.message)
        } finally {
            segmenter.close()
        }
    }

    /** Makes sure the segmentation model is on the device, downloading it if needed. */
    private suspend fun ensureModel(context: Context, segmenter: SubjectSegmenter, onDownloading: () -> Unit): Boolean {
        val installer = ModuleInstall.getClient(context)
        if (installer.areModulesAvailable(segmenter).await().areModulesAvailable()) return true
        onDownloading()
        val finished = CompletableDeferred<Boolean>()
        val listener = InstallStatusListener { update ->
            when (update.installState) {
                ModuleInstallStatusUpdate.InstallState.STATE_COMPLETED -> finished.complete(true)
                ModuleInstallStatusUpdate.InstallState.STATE_FAILED,
                ModuleInstallStatusUpdate.InstallState.STATE_CANCELED -> finished.complete(false)
                else -> Unit
            }
        }
        return try {
            val request = ModuleInstallRequest.newBuilder().addApi(segmenter).setListener(listener).build()
            val response = installer.installModules(request).await()
            if (response.areModulesAlreadyInstalled()) true
            else withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) { finished.await() } ?: false
        } catch (e: Exception) {
            Log.w(StickerSender.TAG, "Segmentation model download failed", e)
            false
        } finally {
            runCatching { installer.unregisterListener(listener) }
        }
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
        addOnSuccessListener { continuation.resume(it) }
        addOnFailureListener { continuation.resumeWithException(it) }
        addOnCanceledListener { continuation.cancel() }
    }
}
