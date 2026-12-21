package com.drak.ai.voice

import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import android.widget.Toast

/** Opens the device's own text-to-speech screens so the user can install/choose an Arabic voice. DRAK installs nothing itself. */
object VoiceSetup {
    fun open(context: Context) {
        val tries = listOf(Intent("com.android.settings.TTS_SETTINGS"), Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA), Intent(android.provider.Settings.ACTION_SETTINGS))
        for (i in tries) {
            try { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (e: Exception) { /* try next */ }
        }
        Toast.makeText(context, "افتح إعدادات الجهاز ← اللغة والإدخال ← تحويل النص إلى كلام وثبّت بيانات الصوت العربي", Toast.LENGTH_LONG).show()
    }
    const val GUIDE = "لتثبيت صوت عربي: إعدادات الجهاز ← اللغة والإدخال (أو إدارة عامة) ← تحويل النص إلى كلام ← المحرك المفضل ← تثبيت بيانات الصوت ← العربية (مصر إن وُجدت)."
}
