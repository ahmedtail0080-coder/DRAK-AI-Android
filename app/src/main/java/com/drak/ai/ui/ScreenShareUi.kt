package com.drak.ai.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.drak.ai.screen.ScreenShareService
import com.drak.ai.screen.ShareState
import kotlinx.coroutines.delay

/** Always-visible strip while any screen-sharing state other than IDLE is active, on every tab, with a stop button. */
@Composable
fun ScreenShareBanner(vm: MeetingViewModel) {
    val st by vm.screenShare.status.collectAsState()
    val ctx = LocalContext.current
    ScreenShareBannerContent(st.state, onStop = { ScreenShareService.stop(ctx) })
}

/** Stateless strip (unit/UI-testable): visible for every state except IDLE. */
@Composable
fun ScreenShareBannerContent(state: ShareState, onStop: () -> Unit) {
    if (state == ShareState.IDLE) return
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                when (state) {
                    ShareState.ACTIVE -> "● مشاركة الشاشة نشطة"
                    ShareState.STOPPING -> "جارٍ إيقاف مشاركة الشاشة…"
                    ShareState.STARTING -> "مشاركة الشاشة تبدأ…"
                    else -> "بانتظار موافقتك على مشاركة الشاشة"
                },
                fontSize = 13.sp, modifier = Modifier.weight(1f),
            )
            if (state == ShareState.ACTIVE || state == ShareState.STARTING) TextButton(onClick = onStop) { Text("إيقاف") }
        }
    }
}

/** Start / cancel / stop / one-frame controls. Nothing is sent to any provider from here. */
@Composable
fun ScreenShareSection(vm: MeetingViewModel) {
    val ctx = LocalContext.current
    val ctl = vm.screenShare
    val st by ctl.status.collectAsState()
    val pending by vm.pendingImage.collectAsState()

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        val granted = res.resultCode == android.app.Activity.RESULT_OK && data != null
        if (ctl.onConsentResult(granted) && data != null) {
            val i = ScreenShareService.startIntent(ctx, res.resultCode, data)
            runCatching { ContextCompat.startForegroundService(ctx, i) }.onFailure { ctl.onStartFailed(it.message ?: "تعذّر تشغيل الخدمة") }
        }
    }
    fun launchConsent() {
        if (!ctl.requestConsent()) return
        val mpm = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        runCatching { consent.launch(mpm.createScreenCaptureIntent()) }.onFailure { ctl.onConsentResult(false) }
    }
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { launchConsent() } // continue even if denied

    // Watchdog: never stay on "starting" forever.
    LaunchedEffect(st.state) { if (st.state == ShareState.STARTING) { delay(10_000); ctl.failIfStillStarting() } }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("مشاركة الشاشة", style = MaterialTheme.typography.titleMedium)
        Text(ctl.honestStatusText(), fontSize = 12.sp)
        Text("لا تبدأ المشاركة إلا بعد موافقتك في نافذة Android الرسمية، ويظهر إشعار وشريط ظاهران طوال الجلسة. لا يُرسل شيء لأي مزود: تأخذ لقطة بنفسك ثم تؤكد الإرسال من هذا التبويب. التطبيقات المحمية (بنوك ونحوها) تظهر سوداء.", fontSize = 11.sp)
        if (st.state == ShareState.IDLE) {
            Button(onClick = {
                if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
                else launchConsent()
            }) { Text("بدء مشاركة الشاشة") }
        }
        if (st.state == ShareState.AWAITING_CONSENT) Text("بانتظار قرارك في نافذة Android…", fontSize = 12.sp)
        if (st.state == ShareState.STARTING) OutlinedButton(onClick = { ScreenShareService.stop(ctx) }) { Text("إلغاء") }
        if (st.state == ShareState.ACTIVE) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.attachScreenFrame() }) { Text("خذ لقطة") }
                OutlinedButton(onClick = { ScreenShareService.stop(ctx) }) { Text("إيقاف المشاركة") }
            }
        }
        if (st.state == ShareState.IDLE && st.lastStop != null) Text(st.lastStop!!.label + (st.detail?.let { " ($it)" } ?: ""), fontSize = 12.sp)
        if (pending != null && st.framesTaken > 0) Text("لقطة جاهزة؛ راجعها في تبويب «الملفات» قبل أي إرسال.", fontSize = 11.sp)
    }
}
