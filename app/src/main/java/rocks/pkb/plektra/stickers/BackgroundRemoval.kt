package rocks.pkb.plektra.stickers

import android.graphics.Bitmap

/**
 * Result of removing the background of a photo, done by `BackgroundRemover`: ML Kit's subject
 * segmentation on the device in regular builds, a stand-in that always reports
 * [Problem.NOT_IN_THIS_BUILD] in F-Droid builds.
 */
internal sealed class BackgroundRemoval {
    /** The subject on a transparent background, the size of the photo. */
    data class Done(val foreground: Bitmap) : BackgroundRemoval()
    data class Failed(val problem: Problem, val detail: String? = null) : BackgroundRemoval()

    enum class Problem {
        /** Built without ML Kit (F-Droid). */
        NOT_IN_THIS_BUILD,
        /** Google Play services missing or too old. */
        NO_PLAY_SERVICES,
        /** The segmentation model could not be downloaded (usually no network). */
        MODEL_NOT_DOWNLOADED,
        /** Nothing in the photo was recognised as a subject. */
        NO_SUBJECT,
        ERROR,
    }
}
