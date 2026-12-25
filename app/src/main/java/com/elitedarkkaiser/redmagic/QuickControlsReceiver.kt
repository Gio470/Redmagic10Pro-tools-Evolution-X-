package com.elitedarkkaiser.redmagic

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean

/** What the notification sends when one of its controls is tapped, or it is swiped away. */
class QuickControlsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext
        when (intent?.action) {
            QuickControls.ACTION_DISMISSED -> AppNotice.onDismissed(app)

            QuickControls.ACTION_SET -> {
                val group = intent.getStringExtra(QuickControls.EXTRA_GROUP)
                val value = intent.getStringExtra(QuickControls.EXTRA_VALUE)
                // The fan is set through a root shell, which is not for this thread. The system
                // is asked to keep the app going until that has returned.
                val pending = goAsync()
                val finished = AtomicBoolean(false)
                val finish = { if (finished.compareAndSet(false, true)) runCatching { pending.finish() } }
                // And told it is over before it would give up on its own. A root manager asking
                // the user whether to allow this can take as long as they do to answer, and the
                // change still goes through when they have.
                Handler(Looper.getMainLooper()).postDelayed({ finish() }, GIVE_BACK_MS)
                Thread({
                    try {
                        QuickControls.set(app, group, value)
                    } finally {
                        finish()
                    }
                }, "quick-controls").start()
            }
        }
    }

    private companion object {
        /** Inside the ten seconds a receiver handled in the foreground is given. */
        const val GIVE_BACK_MS = 8_000L
    }
}
