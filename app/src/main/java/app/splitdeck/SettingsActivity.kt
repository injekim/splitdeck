@file:Suppress("DEPRECATION", "OVERRIDE_DEPRECATION") // Android's own preference screen: AndroidX's would be a new dependency for the same page.

package app.splitdeck

import android.app.Activity
import android.app.UiModeManager
import android.os.Bundle
import android.preference.PreferenceFragment
import android.view.View

/** Opens over the keyboard, which reads the choices again when it comes back. */
class SettingsActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        actionBar?.setDisplayHomeAsUpEnabled(true)
        if (state == null) fragmentManager.beginTransaction().replace(android.R.id.content, Page()).commit()
    }

    override fun onNavigateUp(): Boolean {
        finish()
        return true
    }

    class Page : PreferenceFragment() {
        override fun onCreate(state: Bundle?) {
            super.onCreate(state)
            addPreferencesFromResource(R.xml.preferences)
            findPreference("theme").setOnPreferenceChangeListener { _, mode ->
                // Android remembers this for the app and switches both screens.
                activity.getSystemService(UiModeManager::class.java).setApplicationNightMode((mode as String).toInt())
                true
            }
        }

        override fun onViewCreated(view: View, state: Bundle?) {
            super.onViewCreated(view, state)
            view.fitsSystemWindows = true // Or the title bar covers the top.
        }
    }
}
