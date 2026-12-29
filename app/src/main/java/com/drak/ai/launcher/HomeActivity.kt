package com.drak.ai.launcher

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Bundle
import android.util.LruCache
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.drak.ai.MainActivity
import com.drak.ai.core.AppContainer
import com.drak.ai.core.container
import com.drak.ai.data.TaskItem
import com.drak.ai.orb.CoreFace
import com.drak.ai.tools.AppInfo
import com.drak.ai.tools.SettingsShortcuts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Optional home screen. Not running any service or receiver: clock/battery/network are read only
 * while the screen is RESUMED. Icons are rendered lazily into a small LRU cache.
 */
class HomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val c = applicationContext.container
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Surface(Modifier.fillMaxSize()) { HomeRoot(c) }
                }
            }
        }
    }

    // A normal app: Back leaves it (default behaviour); it never relaunches itself and is not a home-screen candidate unless the owner opts in.
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent) }
}

private class IconCache(maxEntries: Int) {
    private val cache = LruCache<String, androidx.compose.ui.graphics.ImageBitmap>(maxEntries)
    fun get(ctx: Context, pkg: String, px: Int): androidx.compose.ui.graphics.ImageBitmap? {
        cache.get(pkg)?.let { return it }
        return try {
            val d = ctx.packageManager.getApplicationIcon(pkg)
            val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, px, px); d.draw(Canvas(bmp))
            bmp.asImageBitmap().also { cache.put(pkg, it) }
        } catch (e: Exception) { null }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeRoot(c: AppContainer) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val lite = remember { c.liteMode() }
    val icons = remember { IconCache(if (lite) 24 else 48) }
    var drawer by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    var command by remember { mutableStateOf("") }
    var apps by remember { mutableStateOf<List<AppInfo>>(emptyList()) }
    var favs by remember { mutableStateOf<Set<String>>(emptySet()) }
    var tasks by remember { mutableStateOf<List<TaskItem>>(emptyList()) }
    var now by remember { mutableStateOf(Date()) }
    var battery by remember { mutableStateOf("") }
    var online by remember { mutableStateOf(false) }
    val state by c.core.state.collectAsState()
    val level by c.core.level.collectAsState()

    // Refresh only while visible (no background work).
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            withContext(Dispatchers.IO) {
                c.apps.refresh()
                apps = c.apps.all()
                favs = (c.db.getSetting("favorites") ?: "").split(",").filter { it.isNotBlank() }.toSet()
                tasks = c.db.listTasks(false, 3)
            }
            while (true) {
                now = Date()
                val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val lv = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val sc = b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                battery = if (lv >= 0) "${lv * 100 / sc}%" else ""
                val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                online = c.refreshOnline()
                delay(30_000)
            }
        }
    }

    fun toggleFav(pkg: String) {
        favs = if (pkg in favs) favs - pkg else favs + pkg
        c.db.setSetting("favorites", favs.joinToString(","))
    }
    fun openMain(tab: Int, cmd: String? = null) {
        val safeCommand = cmd?.trim()?.take(3000)?.takeIf { it.isNotBlank() }
        val intent = Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, tab)
        if (safeCommand != null) {
            val token = java.util.UUID.randomUUID().toString()
            c.db.setSetting("launcher.pending_command", safeCommand)
            c.db.setSetting("launcher.pending_command_at", System.currentTimeMillis().toString())
            c.db.setSetting("launcher.pending_command_token", token)
            intent.putExtra(MainActivity.EXTRA_INTERNAL_COMMAND_TOKEN, token)
        }
        ctx.startActivity(intent)
    }
    fun launch(pkg: String) { c.apps.launch(pkg) }

    val categories = remember(apps) { apps.map { categoryName(it.category) }.distinct().sorted() }
    val shown = remember(apps, query, category) {
        apps.filter { (category == null || categoryName(it.category) == category) && (query.isBlank() || it.label.contains(query, true)) }
    }

    @Composable
    fun AppCell(a: AppInfo) {
        Column(
            Modifier.padding(4.dp).combinedClickable(onClick = { launch(a.packageName) }, onLongClick = { toggleFav(a.packageName) }),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            icons.get(ctx, a.packageName, if (lite) 72 else 96)?.let { Image(it, a.label, Modifier.size(48.dp)) } ?: Box(Modifier.size(48.dp))
            Text((if (a.packageName in favs) "★ " else "") + a.label, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp)) {
        if (drawer) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { drawer = false }) { Text("← رجوع") }
                OutlinedTextField(query, { query = it }, placeholder = { Text("بحث عن تطبيق") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(category == null, { category = null }, label = { Text("الكل") })
                categories.forEach { cat -> FilterChip(category == cat, { category = if (category == cat) null else cat }, label = { Text(cat) }) }
            }
            Text("اضغط مطولًا لإضافة/إزالة المفضلة. «آخر المستخدمة» تتطلب صلاحية خاصة (Usage Access) ولم تُفعَّل.", fontSize = 10.sp)
            LazyVerticalGrid(GridCells.Adaptive(72.dp), Modifier.weight(1f)) { items(shown, key = { it.packageName }) { AppCell(it) } }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(SimpleDateFormat("HH:mm", Locale.getDefault()).format(now), fontSize = 40.sp)
                    Text(SimpleDateFormat("EEEE d MMMM", Locale("ar")).format(now), fontSize = 13.sp)
                    Text("🔋 $battery  •  " + if (online) "متصل" else "غير متصل (وضع محلي)", fontSize = 12.sp)
                }
                com.drak.ai.ui.CharacterFace(c, state, level, c.core.levelReal.collectAsState().value, animated = !lite, size = 130.dp)
            }
            Text(state.label, fontSize = 12.sp, color = androidx.compose.ui.graphics.Color(0xFF82B1FF))

            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(command, { command = it }, placeholder = { Text("اكتب أمرًا لـ DRAK…") }, singleLine = true, modifier = Modifier.weight(1f))
                TextButton(onClick = { openMain(MainActivity.TAB_CHAT) }) { Text("🎤") }
                Button(onClick = { if (command.isNotBlank()) { openMain(MainActivity.TAB_CHAT, command.trim()); command = "" } }) { Text("نفّذ") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AssistChip({ openMain(MainActivity.TAB_ROOM) }, { Text("غرفة الاجتماع") })
                AssistChip({ openMain(MainActivity.TAB_CHAT) }, { Text("محادثة DRAK") })
                AssistChip({ openMain(MainActivity.TAB_TOOLS) }, { Text("الأدوات") })
                AssistChip({ openMain(MainActivity.TAB_SECURITY) }, { Text("الأمان") })
                AssistChip({ openMain(MainActivity.TAB_TASKS) }, { Text("المهام") })
                AssistChip({ openMain(MainActivity.TAB_GITHUB) }, { Text("GitHub") })
                AssistChip({ openMain(MainActivity.TAB_MEETINGS) }, { Text("الاجتماعات") })
                AssistChip({ openMain(MainActivity.TAB_PROJECTS) }, { Text("المشروعات") })
                AssistChip({ openMain(MainActivity.TAB_FILES) }, { Text("الملفات") })
                AssistChip({ openMain(MainActivity.TAB_PLANS) }, { Text("الخطط") })
                AssistChip({ openMain(MainActivity.TAB_MODELS) }, { Text("المزوّدون") })
                AssistChip({ openMain(MainActivity.TAB_USAGE) }, { Text("الاستهلاك") })
                AssistChip({ openMain(MainActivity.TAB_DIAG) }, { Text("التشخيص") })
                AssistChip({ openMain(MainActivity.TAB_MCP) }, { Text("MCP") })
                AssistChip({ openMain(MainActivity.TAB_SETTINGS) }, { Text("الإعدادات") })
            }

            if (tasks.isNotEmpty()) {
                Text("المهام", fontSize = 12.sp)
                tasks.forEach { Text("• ${it.title}", fontSize = 13.sp) }
            }

            Text("المفضلة", fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            val favApps = apps.filter { it.packageName in favs }
            if (favApps.isEmpty()) Text("لا توجد مفضلة. افتح «كل التطبيقات» واضغط مطولًا على تطبيق.", fontSize = 11.sp)
            else Row(Modifier.horizontalScroll(rememberScrollState())) { favApps.forEach { AppCell(it) } }

            Spacer(Modifier.weight(1f))
            Text("اختصارات الإعدادات", fontSize = 12.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SettingsShortcuts.pages.filter { it.id != "home" }.forEach { p -> AssistChip({ SettingsShortcuts.open(ctx, p.id) }, { Text(p.label) }) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { drawer = true }, modifier = Modifier.weight(1f)) { Text("كل التطبيقات (${apps.size})") }
                OutlinedButton(onClick = { SystemLauncher.openOriginal(ctx) }) { Text("واجهة الهاتف الأصلية") }
            }
        }
    }
}

private fun categoryName(cat: Int): String = when (cat) {
    android.content.pm.ApplicationInfo.CATEGORY_GAME -> "ألعاب"
    android.content.pm.ApplicationInfo.CATEGORY_AUDIO -> "صوت"
    android.content.pm.ApplicationInfo.CATEGORY_VIDEO -> "فيديو"
    android.content.pm.ApplicationInfo.CATEGORY_IMAGE -> "صور"
    android.content.pm.ApplicationInfo.CATEGORY_SOCIAL -> "تواصل"
    android.content.pm.ApplicationInfo.CATEGORY_NEWS -> "أخبار"
    android.content.pm.ApplicationInfo.CATEGORY_MAPS -> "خرائط"
    android.content.pm.ApplicationInfo.CATEGORY_PRODUCTIVITY -> "إنتاجية"
    else -> "أخرى"
}
