package rocks.pkb.plektra.stickers

import android.content.Context
import android.graphics.Bitmap

/** F-Droid builds carry no ML Kit: background removal is not available, keeping the photo is. */
internal object BackgroundRemover {
    @Suppress("UNUSED_PARAMETER")
    suspend fun remove(context: Context, photo: Bitmap, onDownloading: () -> Unit): BackgroundRemoval =
        BackgroundRemoval.Failed(BackgroundRemoval.Problem.NOT_IN_THIS_BUILD)
}
