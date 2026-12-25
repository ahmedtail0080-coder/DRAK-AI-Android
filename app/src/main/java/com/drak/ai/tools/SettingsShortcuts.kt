package com.drak.ai.tools

import android.content.Context
import android.content.Intent
import android.provider.Settings

/** System settings pages reachable with public Intents. DRAK opens them; the user changes the value. */
object SettingsShortcuts {
    data class Page(val id: String, val label: String, val action: String)

    val pages = listOf(
        Page("wifi", "Wi-Fi", Settings.ACTION_WIFI_SETTINGS),
        Page("bluetooth", "Bluetooth", Settings.ACTION_BLUETOOTH_SETTINGS),
        Page("sound", "الصوت", Settings.ACTION_SOUND_SETTINGS),
        Page("display", "الشاشة", Settings.ACTION_DISPLAY_SETTINGS),
        Page("battery", "البطارية", "android.intent.action.POWER_USAGE_SUMMARY"),
        Page("apps", "التطبيقات", Settings.ACTION_APPLICATION_SETTINGS),
        Page("storage", "التخزين", Settings.ACTION_INTERNAL_STORAGE_SETTINGS),
        Page("about", "معلومات الجهاز", Settings.ACTION_DEVICE_INFO_SETTINGS),
        Page("home", "الواجهة الافتراضية", Settings.ACTION_HOME_SETTINGS),
    )

    fun open(context: Context, id: String): Boolean {
        val p = pages.firstOrNull { it.id == id } ?: return false
        return try {
            context.startActivity(Intent(p.action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
        } catch (e: Exception) { false }
    }
}
