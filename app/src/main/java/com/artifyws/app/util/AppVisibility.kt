package com.artifyws.app.util

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Process-wide "is any Aaravune screen on display" flag.
 *
 * Lets background work (the playback progress ticker in particular) relax its
 * cadence while nothing is drawn: a 60ms clock only matters for an on-screen
 * seek bar or lyrics, and running it with the screen off costs battery for
 * no visible benefit. Started-activity counting survives configuration
 * changes (the new instance starts before the old one stops).
 */
object AppVisibility {
    private val startedActivities = AtomicInteger(0)
    private val installed = AtomicBoolean(false)

    /** True while at least one activity is started (visible to the user). */
    val isVisible: Boolean
        get() = startedActivities.get() > 0

    @Volatile
    private var resumedActivity: Activity? = null

    /**
     * The foreground activity, or null when none is resumed. Needed by flows
     * that must present UI from a process-wide context (Credential Manager's
     * account picker refuses an application context).
     */
    val currentActivity: Activity?
        get() = resumedActivity

    fun install(application: Application) {
        if (!installed.compareAndSet(false, true)) return
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities.incrementAndGet()
                com.artifyws.app.diagnostics.SessionMarker.noteActivity(application, uiVisible = true)
            }

            override fun onActivityStopped(activity: Activity) {
                // Never go negative if a callback is ever missed.
                val left = startedActivities.updateAndGet { (it - 1).coerceAtLeast(0) }
                if (left == 0) {
                    com.artifyws.app.diagnostics.SessionMarker.noteActivity(application, uiVisible = false)
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

            override fun onActivityResumed(activity: Activity) {
                resumedActivity = activity
            }

            override fun onActivityPaused(activity: Activity) {
                if (resumedActivity === activity) resumedActivity = null
            }

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) {
                // Hard leak guard: never hold a destroyed instance.
                if (resumedActivity === activity) resumedActivity = null
            }
        })
    }
}
