package com.drak.ai.security

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings

enum class PermState { GRANTED, DENIED, NORMAL_AUTO, INFO }

/** One row of the permission table the user can see. */
data class AppPermission(
    val id: String,
    val name: String,
    val purpose: String,
    val reason: String,
    val android: String?,          // null = not a runtime permission
    val enableHow: String,
    val revokeHow: String,
)

class PermissionCenter(private val context: Context) {

    val all = listOf(
        AppPermission(
            "mic", "الميكروفون", "الإملاء الصوتي (زر 🎤 فقط)",
            "لا يُشغَّل إلا بضغطك على الزر؛ لا يوجد استماع في الخلفية.",
            Manifest.permission.RECORD_AUDIO,
            "اضغط «منح» ثم وافق في نافذة النظام.", "من إعدادات التطبيق في النظام ← الأذونات.",
        ),
        AppPermission(
            "internet", "الإنترنت", "الاتصال بـ OpenAI وAnthropic وغيرهما",
            "النماذج السحابية تحتاج اتصالًا.", Manifest.permission.INTERNET,
            "يُمنح تلقائيًا عند التثبيت.", "اقطع الاتصال أو احذف مفاتيح API.",
        ),
        AppPermission(
            "network_state", "حالة الشبكة", "معرفة هل الجهاز متصل (وضع Offline)",
            "لعرض حالة الاتصال دون إجراء طلبات.", Manifest.permission.ACCESS_NETWORK_STATE,
            "يُمنح تلقائيًا عند التثبيت.", "—",
        ),
        AppPermission(
            "set_alarm", "ضبط المؤقت", "أداة المؤقت (تُفتح عبر تطبيق الساعة)",
            "لتشغيل مؤقت بطلبك فقط.", "com.android.alarm.permission.SET_ALARM",
            "يُمنح تلقائيًا عند التثبيت.", "عطّل أداة set_timer من مركز الأدوات.",
        ),
    )

    fun isGranted(permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun state(p: AppPermission): PermState = when {
        p.android == null -> PermState.INFO
        isGranted(p.android) -> PermState.GRANTED
        p.android == Manifest.permission.RECORD_AUDIO -> PermState.DENIED
        else -> PermState.NORMAL_AUTO
    }

    fun isDefaultLauncher(): Boolean {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName == context.packageName
    }

    private val alias get() = android.content.ComponentName(context, "com.drak.ai.launcher.HomeLauncherAlias")

    /** True only if the owner turned the optional home-screen role on (the alias is disabled by default). */
    fun homeRoleEnabled(): Boolean = context.packageManager.getComponentEnabledSetting(alias) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    /** Opt-in/out. Enabling only makes DRAK AI a candidate; Android's own Home settings decide the default (it is never switched by code). */
    fun setHomeRole(on: Boolean) {
        context.packageManager.setComponentEnabledSetting(alias,
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP)
    }

    fun homeSettingsIntent(): Intent = Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun appSettingsIntent(): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
