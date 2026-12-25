package com.drak.ai.ui

import com.drak.ai.MainActivity

/** Five top-level sections; every existing screen is still reachable as a sub-page (nothing was removed). */
object Nav {
    class Section(val title: String, val pages: List<Int>)

    /** Page labels by page id (index == MainActivity.TAB_* constant). */
    val pageLabels = listOf(
        "الغرفة", "المحادثة", "النماذج", "المهام", "الأدوات", "الذاكرة", "الأمان", "الإعدادات", "الملفات والمشاريع", "GitHub", "الاستهلاك",
        "الاجتماعات", "المحادثات", "المشروعات", "الخطط", "الملفات", "التشخيص", "MCP", "الرؤية", "الواجهة",
    )

    val sections = listOf(
        Section("الرئيسية", listOf(MainActivity.TAB_HOME, MainActivity.TAB_CHAT, MainActivity.TAB_CONVS)),
        Section("الاجتماعات", listOf(MainActivity.TAB_MEETINGS, MainActivity.TAB_ROOM)),
        Section("مساحة العمل", listOf(MainActivity.TAB_PROJECTS, MainActivity.TAB_WORKSPACE, MainActivity.TAB_FILES, MainActivity.TAB_TASKS, MainActivity.TAB_PLANS, MainActivity.TAB_GITHUB)),
        Section("الأدوات والذاكرة", listOf(MainActivity.TAB_TOOLS, MainActivity.TAB_MEMORY, MainActivity.TAB_VISION, MainActivity.TAB_MCP)),
        Section("الإعدادات", listOf(MainActivity.TAB_SETTINGS, MainActivity.TAB_MODELS, MainActivity.TAB_SECURITY, MainActivity.TAB_USAGE, MainActivity.TAB_DIAG)),
    )

    fun sectionOf(page: Int): Int = sections.indexOfFirst { page in it.pages }.coerceAtLeast(0)
    fun label(page: Int): String = pageLabels.getOrElse(page) { "؟" }
    /** Every page id appears in exactly one section. */
    fun allPages(): List<Int> = sections.flatMap { it.pages }
}
