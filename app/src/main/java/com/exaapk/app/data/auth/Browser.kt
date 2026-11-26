package com.exaapk.app.data.auth

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import com.exaapk.app.core.ExaException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The browser side of one sign-in attempt. */
internal interface BrowserSession {
    /** Shows [url]. Throws [ExaException] when no browser can show it. */
    suspend fun open(url: String)

    /** Returns once the user is back in the app after [open] (by any route, redirect or not). */
    suspend fun awaitReturn()

    /** Releases listeners; safe to call more than once. */
    fun close()
}

/**
 * Opens the sign-in page in a Custom Tab (or the default browser when no Custom Tabs provider is
 * installed) and notices when the launching activity is resumed again.
 */
internal class CustomTabsBrowserSession(private val activity: Activity) : BrowserSession {

    private val returned = CompletableDeferred<Unit>()

    private val callbacks = object : Application.ActivityLifecycleCallbacks {
        private var left = false

        // Matched by class: the activity may be recreated (rotation, theme change) while the tab is open.
        override fun onActivityPaused(a: Activity) {
            if (a.javaClass == activity.javaClass) left = true
        }

        override fun onActivityResumed(a: Activity) {
            if (left && a.javaClass == activity.javaClass) returned.complete(Unit)
        }

        override fun onActivityCreated(a: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityStarted(a: Activity) = Unit
        override fun onActivityStopped(a: Activity) = Unit
        override fun onActivitySaveInstanceState(a: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(a: Activity) = Unit
    }

    override suspend fun open(url: String) = withContext(Dispatchers.Main.immediate) {
        activity.application.registerActivityLifecycleCallbacks(callbacks)
        if (!openInBrowser(activity, url)) {
            close()
            throw ExaException(ExaException.Kind.UNKNOWN, "No browser is available to sign in.")
        }
    }

    override suspend fun awaitReturn() = returned.await()

    override fun close() {
        activity.application.unregisterActivityLifecycleCallbacks(callbacks)
    }
}

/**
 * Opens [url] in a Custom Tab from the user's preferred browser that supports them, else in any
 * browser through `ACTION_VIEW`. Returns false when nothing on the device can open it.
 */
internal fun openInBrowser(context: Context, url: String): Boolean {
    val uri = url.toUri()
    val newTask = context !is Activity
    val provider = customTabsProvider(context)
    if (provider != null) {
        val tab = CustomTabsIntent.Builder()
            .setShowTitle(true)
            .setColorScheme(CustomTabsIntent.COLOR_SCHEME_SYSTEM)
            .build()
        tab.intent.setPackage(provider)
        if (newTask) tab.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            tab.launchUrl(context, uri)
            return true
        } catch (_: ActivityNotFoundException) {
            // Provider vanished between the query and the launch; fall through to a plain browser.
        }
    }
    val view = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
    if (newTask) view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        context.startActivity(view)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

/** The default browser if it supports Custom Tabs, else the first installed browser that does. */
private fun customTabsProvider(context: Context): String? {
    val pm = context.packageManager
    val probe = Intent(Intent.ACTION_VIEW, "https://exa.ai".toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
    val default = pm.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    val browsers = pm.queryIntentActivities(probe, PackageManager.MATCH_ALL).map { it.activityInfo.packageName }
    val candidates = (listOfNotNull(default) + browsers).distinct()
    return CustomTabsClient.getPackageName(context, candidates, true)
}
