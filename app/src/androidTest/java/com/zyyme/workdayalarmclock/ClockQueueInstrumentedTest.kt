package com.zyyme.workdayalarmclock

import android.content.Intent
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ClockQueueInstrumentedTest {
    @Test
    fun dynamicFaceShowsQrAndAddressOnlyForEmptyQueue() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = FaceClockActivity.intent(instrumentation.targetContext, ClockStyle.DYNAMIC)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        try {
            instrumentation.runOnMainSync {
                activity.findViewById<View>(R.id.tv_song_name).performClick()
            }
            // Wait for the initial service response before simulating queue updates.
            val deadline = android.os.SystemClock.uptimeMillis() + 5500L
            while (PlayQueueStore.loading && android.os.SystemClock.uptimeMillis() < deadline) {
                android.os.SystemClock.sleep(50)
            }
            // Leave the UI listener attached but stop live refreshes during the synthetic sequence.
            instrumentation.runOnMainSync { PlayQueueStore.setActive(false) }
            fun checkQueue(revision: Int, empty: Boolean) {
                PlayQueueStore.onLine("QLIST $revision 0 ${if (empty) 0 else 1}")
                if (!empty) PlayQueueStore.onLine("QITEM 0 测试条目")
                PlayQueueStore.onLine("QEND $revision")
                // QEND posts the listener callback from inside the main-thread parser.
                instrumentation.runOnMainSync { assertEquals(revision, PlayQueueStore.rev) }
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    assertEquals(revision, PlayQueueStore.rev)
                    assertEquals(empty, PlayQueueStore.items().isEmpty())
                    val qr = activity.findViewById<ImageView>(R.id.iv_playlist_empty_qr)
                    val list = activity.findViewById<View>(R.id.clock_queue_list)
                    assertEquals(empty, qr.isShown)
                    assertEquals(!empty, list.isShown)
                    if (empty) {
                        assertNotNull(qr.drawable)
                        val address = activity.findViewById<TextView>(R.id.tv_playlist_empty_text)
                        assertEquals(MeService.consoleHostUrl(), address.text.toString())
                    }
                }
            }
            checkQueue(711, true)
            checkQueue(712, false)
            checkQueue(713, true)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
