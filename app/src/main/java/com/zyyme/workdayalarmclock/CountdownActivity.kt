package com.zyyme.workdayalarmclock

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.core.view.ViewCompat

/** Shared by the clock screens and their settings. Closing the panel never cancels the timer. */
abstract class CountdownActivity : ScreenShapeActivity(), CountdownStore.Listener {
    private var countdown: Dialog? = null
    private var panel: CountdownPanel? = null

    override fun onStart() {
        super.onStart()
        CountdownStore.ensureLoaded(this)
        CountdownStore.addListener(this)
        onCountdownChanged()
    }

    override fun onStop() {
        CountdownStore.removeListener(this)
        countdown?.dismiss()
        super.onStop()
    }

    override fun onCountdownChanged() {
        when (CountdownStore.consumeOverlayAction()) {
            CountdownStore.OVERLAY_HIDE -> countdown?.dismiss()
            CountdownStore.OVERLAY_SHOW -> if (CountdownStore.state == CountdownStore.STATE_RUNNING) showCountdown()
        }
        if (CountdownStore.state == CountdownStore.STATE_FINISHED) showCountdown()
        panel?.render()
    }

    protected fun showCountdown() {
        if (countdown != null || isFinishing) return
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val overlay = FrameLayout(this)
        val card = layoutInflater.inflate(R.layout.view_countdown_panel, overlay, false)
        overlay.addView(card)
        card.isClickable = true
        overlay.setOnClickListener { dialog.dismiss() }
        val controller = CountdownPanel(this, card) { dialog.dismiss() }
        val surface = tonalSurface(.06f)
        val mask = OverlayPanelSpec.CircleMaskDrawable(surface)
        overlay.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val w = right - left
            val h = bottom - top
            if (w <= 0 || h <= 0 || (w == oldRight - oldLeft && h == oldBottom - oldTop)) {
                return@addOnLayoutChangeListener
            }
            val round = screenShape.geometry.curved
            val metrics = OverlayPanelSpec.measure(w, h, resources.displayMetrics.density, round)
            val place = OverlayPanelSpec.placeCard(metrics, w, h, round)
            card.layoutParams = FrameLayout.LayoutParams(place.width, place.height, place.gravity).apply {
                topMargin = place.topMargin
            }
            if (round) {
                mask.setCircle(OverlayPanelSpec.maskDiameter(metrics, w), w / 2f)
                ViewCompat.setBackground(overlay, mask)
                ViewCompat.setBackground(card, null)
            } else {
                ViewCompat.setBackground(overlay, null)
                ViewCompat.setBackground(card, materialShape(surface, if (metrics.fullScreen) 0 else 28))
            }
            controller.fit(place.width, place.height, round)
        }
        dialog.setContentView(overlay)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            setLayout(-1, -1)
        }
        dialog.setOnDismissListener {
            controller.detach()
            if (countdown === dialog) {
                countdown = null
                panel = null
            }
        }
        countdown = dialog
        panel = controller
        dialog.show()
        controller.attach()
    }
}
