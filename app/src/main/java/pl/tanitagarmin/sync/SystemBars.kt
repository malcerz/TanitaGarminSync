package pl.tanitagarmin.sync

import android.app.Activity
import android.content.res.Configuration
import android.util.Log
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat

/** Only access the platform insets controller after setContentView and attachment. */
internal object SystemBars {
    fun applyAfterContent(activity: Activity) {
        val decor = activity.window.decorView
        decor.post {
            if (activity.isFinishing || activity.isDestroyed || !decor.isAttachedToWindow) return@post
            val dark = activity.resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            try {
                WindowCompat.getInsetsController(activity.window, decor).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
                ViewCompat.requestApplyInsets(decor)
            } catch (e: Exception) {
                // Styling system bars is optional; never close the activity because of it.
                Log.w("TanitaSystemBars", "Unable to apply system bar appearance", e)
            }
        }
    }
}
