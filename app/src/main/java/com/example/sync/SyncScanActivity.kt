package com.example.sync

import android.view.Gravity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.journeyapps.barcodescanner.CaptureActivity
import com.journeyapps.barcodescanner.DecoratedBarcodeView

/**
 * The sync code scanner's camera screen: ZXing's capture screen (zxing-android-embedded), declared
 * upright in the manifest (the library's own screen is landscape). Android 15+ draws every screen
 * edge to edge, so the line of text under the picture is moved above the navigation bar.
 */
class SyncScanActivity : CaptureActivity() {

    override fun initializeContent(): DecoratedBarcodeView {
        val view = super.initializeContent()
        val status = view.statusView
        val gap = (STATUS_GAP_DP * resources.displayMetrics.density).toInt()
        status.gravity = Gravity.CENTER_HORIZONTAL
        status.updatePadding(left = gap, right = gap, bottom = gap)
        ViewCompat.setOnApplyWindowInsetsListener(status) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.updatePadding(bottom = bars.bottom + gap)
            insets
        }
        return view
    }

    private companion object {
        const val STATUS_GAP_DP = 32
    }
}
