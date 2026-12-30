# DRAK AI — button audit (UX review pass)

**Method and honesty note.** The list below was extracted automatically from the Compose sources (Button / TextButton / OutlinedButton / FilterChip / AssistChip). It records the screen, the visible label, and the first part of the click handler found in code. "Handler found" means the code calls something; it does **not** mean the button was pressed in a test or on a phone. No row is marked PASS unless a test named in the last column exercised it. Rows whose label or handler could not be parsed are marked **Manual check**. Nothing here was run on an OPPO A3s.

Status legend: PASS (covered by a named test) · NOT TESTED (handler present, no test clicks it) · MANUAL CHECK (parser could not read label/handler) · FAIL / BLOCKED / NOT IMPLEMENTED (none found by this method; none claimed).

Covered by tests: mic/stop/cancel flow logic (VoiceLifecycleTest, JVM, fake engine), send guard (view-model `ask`, DahroogaUiTest/ JVM guards), navigation structure (NavTest), face/kill switch (DahroogaUiTest), screen-share and camera screens (ScreenShareUiTest, VisionScreenTest), meetings list (MeetingsUiTest).

| Screen | Label | Handler (start) | Status |
|---|---|---|---|
| ChatScreen | ⏹ إيقاف | `vm.speaker.stop()` | NOT TESTED (handler found) |
| ChatScreen | (?) | `` | MANUAL CHECK |
| ChatScreen | (?) | `advanced = !advanced` | MANUAL CHECK |
| ChatScreen | ＋ جديدة | `vm.agent.newConversation(conv?.projectId); vm.bump()` | NOT TESTED (handler found) |
| ChatScreen | تلقائي | `` | MANUAL CHECK |
| ChatScreen | (?) | `` | MANUAL CHECK |
| ChatScreen | (?) | `` | MANUAL CHECK |
| ChatScreen | ${r}x | `` | MANUAL CHECK |
| ChatScreen | 🔈 جرّب الصوت | `vm.speaker.speak("أهلًا، أنا دحروجة. ده اختبار الصوت.")` | NOT TESTED (handler found) |
| ChatScreen | تثبيت/اختيار صوت | `com.drak.ai.voice.VoiceSetup.open(ctx)` | NOT TESTED (handler found) |
| ChatScreen | إلغاء | `` | MANUAL CHECK |
| ChatScreen | إلغاء | `vm.cancelAgent()` | NOT TESTED (handler found) |
| ChatScreen | إرسال | `if (vm.ask(choice, input)) input = ""` | NOT TESTED (handler found) |
| ChatScreen | موافقة | `vm.agent.decide(true)` | NOT TESTED (handler found) |
| ChatScreen | رفض | `vm.agent.decide(false)` | NOT TESTED (handler found) |
| ConversationsScreen | النشطة | `` | MANUAL CHECK |
| ConversationsScreen | المؤرشفة | `` | MANUAL CHECK |
| ConversationsScreen | ＋ محادثة جديدة | `vm.agent.newConversation(); vm.bump(); onOpened()` | NOT TESTED (handler found) |
| ConversationsScreen | فتح | `if (vm.agent.open(c.id)) { vm.bump(); onOpened()` | NOT TESTED (handler found) |
| ConversationsScreen | إعادة تسمية | `rename = c; renameText = c.title` | NOT TESTED (handler found) |
| ConversationsScreen | مشروع | `attach = c` | NOT TESTED (handler found) |
| ConversationsScreen | تلخيص | `vm.summarizeConversation(c.id)` | NOT TESTED (handler found) |
| ConversationsScreen | حذف | `db.conversations.setArchived(c.id, !c.archived); vm.agent.refresh(); l` | NOT TESTED (handler found) |
| ConversationsScreen | حذف | `delete = c` | NOT TESTED (handler found) |
| ConversationsScreen | عرض المزيد | `pages++` | NOT TESTED (handler found) |
| ConversationsScreen | حفظ | `db.conversations.rename(c.id, renameText); rename = null; local++; vm.` | NOT TESTED (handler found) |
| ConversationsScreen | إلغاء | `rename = null` | NOT TESTED (handler found) |
| ConversationsScreen | (?) | `` | MANUAL CHECK |
| ConversationsScreen | تراجع | `delete = null` | NOT TESTED (handler found) |
| ConversationsScreen | بدون مشروع (فصل) | `db.conversations.setProject(c.id, null); attach = null; vm.agent.refre` | NOT TESTED (handler found) |
| ConversationsScreen | (?) | `db.conversations.setProject(c.id, p.id); attach = null; vm.agent.refre` | MANUAL CHECK |
| ConversationsScreen | إغلاق | `attach = null` | NOT TESTED (handler found) |
| DiagnosticsScreen | تحديث التقرير | `clip.setText(AnnotatedString(report)); copied = true` | NOT TESTED (handler found) |
| DiagnosticsScreen | تحديث التقرير | `local++; refreshedAt = System.currentTimeMillis()` | NOT TESTED (handler found) |
| DiagnosticsScreen | (?) | `vm.checkUpdate()` | MANUAL CHECK |
| DiagnosticsScreen | مسح سجل الانهيار | `app.crash.clear(); local++` | NOT TESTED (handler found) |
| FilesScreen | إضافة ملف | `picker.launch(arrayOf("text/*", "application/pdf", "application/json",` | NOT TESTED (handler found) |
| FilesScreen | اختيار صورة | `imgPicker.launch(arrayOf("image/*"))` | NOT TESTED (handler found) |
| FilesScreen | (?) | `` | MANUAL CHECK |
| FilesScreen | (?) | `` | MANUAL CHECK |
| FilesScreen | (?) | `confirmImage = true` | MANUAL CHECK |
| FilesScreen | إزالة الصورة | `vm.clearImage()` | NOT TESTED (handler found) |
| FilesScreen | حذف | `open = if (open == f.id) null else f.id; query = ""; question = ""` | NOT TESTED (handler found) |
| FilesScreen | حذف | `confirmDelete = f.id` | NOT TESTED (handler found) |
| FilesScreen | (?) | `` | MANUAL CHECK |
| FilesScreen | (?) | `confirmAsk = f.id` | MANUAL CHECK |
| FilesScreen | أرسل | `vm.askImage(imgQuestion, p.config.id); confirmImage = false` | NOT TESTED (handler found) |
| FilesScreen | إلغاء | `confirmImage = false` | NOT TESTED (handler found) |
| FilesScreen | أرسل | `vm.askFile(id, question, p.config.id); confirmAsk = null` | NOT TESTED (handler found) |
| FilesScreen | إلغاء | `confirmAsk = null` | NOT TESTED (handler found) |
| FilesScreen | حذف | `db.files.delete(id); if (open == id) open = null; confirmDelete = null` | NOT TESTED (handler found) |
| FilesScreen | إلغاء | `confirmDelete = null` | NOT TESTED (handler found) |
| GitHubScreen | (?) | `` | MANUAL CHECK |
| GitHubScreen | (?) | `` | MANUAL CHECK |
| GitHubScreen | فتح المستودع على GitHub | `uriHandler.openUri("https://github.com/${repo.fullName` | NOT TESTED (handler found) |
| GitHubScreen | تشغيل | `pendingWorkflow = workflow` | NOT TESTED (handler found) |
| GitHubScreen | تحديث | `run { runs = api.runs(repo.fullName); message = "تم تحديث سجل التشغيلا` | NOT TESTED (handler found) |
| GitHubScreen | فتح تفاصيل التشغيل والـ Artifacts | `if (entry.htmlUrl.isNotBlank()) uriHandler.openUri(entry.htmlUrl)` | NOT TESTED (handler found) |
| GitHubScreen | (?) | `` | MANUAL CHECK |
| GitHubScreen | إلغاء | `pendingWorkflow = null` | NOT TESTED (handler found) |
| ListeningBar | تم | `d.stop()` | NOT TESTED (handler found) |
| ListeningBar | إلغاء | `d.cancel()` | NOT TESTED (handler found) |
| ListeningBar | حسنًا | `d.dismissMessage()` | NOT TESTED (handler found) |
| McpScreen | إضافة Context7 الرسمي | `msg = mcp.addContext7(tok).fold({ "أُضيف Context7 (لم يتصل بعد)"` | NOT TESTED (handler found) |
| McpScreen | قطع | `busy = s.id; vm.viewModelScope.launch { val r = mcp.connect(s.id); msg` | NOT TESTED (handler found) |
| McpScreen | قطع | `mcp.disconnect(s.id); local++` | NOT TESTED (handler found) |
| McpScreen | حذف | `confirmRemove = s.id` | NOT TESTED (handler found) |
| McpScreen | إضافة | `msg = mcp.add(label, url, tok).fold({ "أُضيف الخادم"` | NOT TESTED (handler found) |
| McpScreen | حذف | `mcp.remove(id); confirmRemove = null; local++` | NOT TESTED (handler found) |
| McpScreen | إلغاء | `confirmRemove = null` | NOT TESTED (handler found) |
| MeetingScreen | السجل | `vm.showExport()` | NOT TESTED (handler found) |
| MeetingScreen | الإعدادات | `` | MANUAL CHECK |
| MeetingScreen | (?) | `` | MANUAL CHECK |
| MeetingScreen | بدء الاجتماع | `m.start(topic)` | NOT TESTED (handler found) |
| MeetingScreen | (?) | `` | MANUAL CHECK |
| MeetingScreen | السماح بالرد على بعضهم | `` | MANUAL CHECK |
| MeetingScreen | ⏸ مقاطعة | `m.interrupt()` | NOT TESTED (handler found) |
| MeetingScreen | ⏹ إنهاء | `m.stop()` | NOT TESTED (handler found) |
| MeetingScreen | للجميع | `` | MANUAL CHECK |
| MeetingScreen | (?) | `` | MANUAL CHECK |
| MeetingScreen | اعتماد قرار | `if (input.isNotBlank()) { m.approve(input); input = ""` | NOT TESTED (handler found) |
| MeetingScreen | 🎤 | `` | MANUAL CHECK |
| MeetingScreen | (?) | `` | MANUAL CHECK |
| MeetingScreen | إغلاق | `vm.closeExport()` | NOT TESTED (handler found) |
| MeetingsScreen | اجتماع جديد | `` | MANUAL CHECK |
| MeetingsScreen | الكل | `` | MANUAL CHECK |
| MeetingsScreen | (?) | `` | MANUAL CHECK |
| MeetingsScreen | المدير | `` | MANUAL CHECK |
| MeetingsScreen | (?) | `` | MANUAL CHECK |
| MeetingsScreen | (?) | `` | MANUAL CHECK |
| MeetingsScreen | إلغاء | `onDone(editId)` | NOT TESTED (handler found) |
| MeetingsScreen | الاجتماع غير موجود | `` | MANUAL CHECK |
| MeetingsScreen | ‹ القائمة | `` | MANUAL CHECK |
| MeetingsScreen | ابدأ | `c.meetingRunner.start(id).onFailure { msg = it.message` | NOT TESTED (handler found) |
| MeetingsScreen | تعديل | `` | MANUAL CHECK |
| MeetingsScreen | استعادة (الأجزاء غير المنفّذة فقط) | `c.meetingRunner.resume(id).onFailure { msg = it.message` | NOT TESTED (handler found) |
| MeetingsScreen | إيقاف | `confirm = "stop"` | NOT TESTED (handler found) |
| MeetingsScreen | حذف | `confirm = "delete"` | NOT TESTED (handler found) |
| MeetingsScreen | إعادة يدوية | `confirm = "retry:${u.key` | NOT TESTED (handler found) |
| MeetingsScreen | عرض المزيد | `pages++` | NOT TESTED (handler found) |
| MeetingsScreen | أوافق على هذا الطلب | `c.meetingRunner.decideOverride(true)` | NOT TESTED (handler found) |
| MeetingsScreen | ارفض | `c.meetingRunner.decideOverride(false)` | NOT TESTED (handler found) |
| MeetingsScreen | (?) | `` | MANUAL CHECK |
| MeetingsScreen | تراجع | `confirm = null` | NOT TESTED (handler found) |
| MemoryScreen | الكل | `` | MANUAL CHECK |
| MemoryScreen | (?) | `` | MANUAL CHECK |
| MemoryScreen | (?) | `` | MANUAL CHECK |
| MemoryScreen | تعديل | `editing = m; editText = m.content` | NOT TESTED (handler found) |
| MemoryScreen | حذف | `repo.delete(m.id); local++` | NOT TESTED (handler found) |
| MemoryScreen | ✕ $pat | `` | MANUAL CHECK |
| MemoryScreen | منع | `repo.addBlock(blockText); blockText = ""; local++` | NOT TESTED (handler found) |
| MemoryScreen | تصدير هذا النطاق | `export.launch("drak-memory.json")` | NOT TESTED (handler found) |
| MemoryScreen | حذف المنتهية | `repo.purgeExpired(); local++` | NOT TESTED (handler found) |
| MemoryScreen | مسح هذا النطاق | `confirmClear = true` | NOT TESTED (handler found) |
| MemoryScreen | حفظ | `msg = if (repo.update(m.id, editText)) null else "لا يمكن حفظ هذا النص` | NOT TESTED (handler found) |
| MemoryScreen | إلغاء | `editing = null` | NOT TESTED (handler found) |
| MemoryScreen | مسح | `repo.clear(scope); confirmClear = false; local++` | NOT TESTED (handler found) |
| MemoryScreen | إلغاء | `confirmClear = false` | NOT TESTED (handler found) |
| ModelsScreen | حفظ النموذج | `vm.providers.setModel(c.id, model); tick++` | NOT TESTED (handler found) |
| ModelsScreen | (?) | `` | MANUAL CHECK |
| ModelsScreen | (?) | `` | MANUAL CHECK |
| ModelsScreen | حذف | `vm.providers.remove(c.id); tick++` | NOT TESTED (handler found) |
| ModelsScreen | (?) | `` | MANUAL CHECK |
| ModelsScreen | (?) | `showAdd = !showAdd` | MANUAL CHECK |
| ModelsScreen | إضافة | `err = vm.providers.addCustom(name, url, model, key); if (err == null) ` | NOT TESTED (handler found) |
| PlansScreen | (?) | `` | MANUAL CHECK |
| PlansScreen | إعادة يدوية للخطوة ${s.ord + 1} | `confirmUnknown = s.id` | NOT TESTED (handler found) |
| PlansScreen | (?) | `open = if (open == p.id) null else p.id` | MANUAL CHECK |
| PlansScreen | (?) | `err = o.approve(p.id).exceptionOrNull()?.message ?: o.execute(p.id).ex` | MANUAL CHECK |
| PlansScreen | إيقاف | `o.stop()` | NOT TESTED (handler found) |
| PlansScreen | إلغاء الخطة | `err = o.cancel(p.id).exceptionOrNull()?.message; local++` | NOT TESTED (handler found) |
| PlansScreen | حذف | `db.plans.delete(p.id); local++` | NOT TESTED (handler found) |
| PlansScreen | أعد المحاولة | `err = o.retryUnknown(sid).exceptionOrNull()?.message; confirmUnknown =` | NOT TESTED (handler found) |
| PlansScreen | تراجع | `confirmUnknown = null` | NOT TESTED (handler found) |
| ProjectsScreen | إنشاء مشروع | `if (name.isBlank()) err = "اسم المشروع مطلوب" else { val id = db.proje` | NOT TESTED (handler found) |
| ProjectsScreen | إظهار المؤرشفة | `` | MANUAL CHECK |
| ProjectsScreen | فتح | `onOpen(p.id)` | NOT TESTED (handler found) |
| ProjectsScreen | المشروع غير موجود | `` | MANUAL CHECK |
| ProjectsScreen | ‹ المشروعات | `` | MANUAL CHECK |
| ProjectsScreen | (?) | `` | MANUAL CHECK |
| ProjectsScreen | حفظ التعديلات | `db.projects.update(id, description = desc, goals = goals, summary = su` | NOT TESTED (handler found) |
| ProjectsScreen | حذف | `db.projects.deleteTask(t.id); local++` | NOT TESTED (handler found) |
| ProjectsScreen | إضافة | `if (task.isNotBlank()) { db.projects.addTask(id, task); task = ""; loc` | NOT TESTED (handler found) |
| ProjectsScreen | ＋ محادثة جديدة في هذا المشروع | `vm.agent.newConversation(id); vm.bump(); onOpenConversation()` | NOT TESTED (handler found) |
| ProjectsScreen | (?) | `if (vm.agent.open(c.id)) { vm.bump(); onOpenConversation()` | MANUAL CHECK |
| ProjectsScreen | حذف | `db.memory.delete(m.id); local++` | NOT TESTED (handler found) |
| ProjectsScreen | حفظ | `val r = db.memory.add("fact", mem, id, "user"); note = if (r > 0) null` | NOT TESTED (handler found) |
| ProjectsScreen | مسح ذاكرة هذا المشروع | `clearMem = true` | NOT TESTED (handler found) |
| ProjectsScreen | حفظ | `db.projects.checkpoint(id, cpLabel); cpLabel = ""; local++` | NOT TESTED (handler found) |
| ProjectsScreen | ${c.label} • ${pf.format(Date(c.ts))} | `restoreId = c.id` | NOT TESTED (handler found) |
| ProjectsScreen | حذف المشروع | `confirmDelete = true` | NOT TESTED (handler found) |
| ProjectsScreen | حذف | `db.projects.delete(id); vm.agent.refresh(); confirmDelete = false; onB` | NOT TESTED (handler found) |
| ProjectsScreen | تراجع | `confirmDelete = false` | NOT TESTED (handler found) |
| ProjectsScreen | استعادة | `note = if (db.projects.restore(cid)) "تمت الاستعادة" else "تعذّرت الاس` | NOT TESTED (handler found) |
| ProjectsScreen | تراجع | `restoreId = null` | NOT TESTED (handler found) |
| ProjectsScreen | مسح | `db.memory.clear(id); clearMem = false; local++` | NOT TESTED (handler found) |
| ProjectsScreen | تراجع | `clearMem = false` | NOT TESTED (handler found) |
| ScreenShareUi | إيقاف | `` | MANUAL CHECK |
| ScreenShareUi | (?) | `` | MANUAL CHECK |
| ScreenShareUi | إلغاء | `ScreenShareService.stop(ctx)` | NOT TESTED (handler found) |
| ScreenShareUi | خذ لقطة | `vm.attachScreenFrame()` | NOT TESTED (handler found) |
| ScreenShareUi | إيقاف المشاركة | `ScreenShareService.stop(ctx)` | NOT TESTED (handler found) |
| SecurityScreen | منح | `` | MANUAL CHECK |
| SecurityScreen | إلغاء من إعدادات النظام | `` | MANUAL CHECK |
| SecurityScreen | فتح إعدادات الشاشة الرئيسية في النظام | `try { ctxHome.startActivity(vm.permissions.homeSettingsIntent())` | NOT TESTED (handler found) |
| SecurityScreen | حذف كل المفاتيح | `confirmKeys = true` | NOT TESTED (handler found) |
| SecurityScreen | (?) | `` | MANUAL CHECK |
| SecurityScreen | نسخ احتياطي | `` | MANUAL CHECK |
| SecurityScreen | استعادة | `` | MANUAL CHECK |
| SecurityScreen | تم الاطلاع | `vm.db.acknowledgeAuditDegraded()` | NOT TESTED (handler found) |
| SecurityScreen | فحص السلامة | `report = vm.db.verifyAudit()` | NOT TESTED (handler found) |
| SecurityScreen | إعادة إنشاء النقطة المرجعية | `vm.db.resetAuditAnchor(); report = vm.db.verifyAudit()` | NOT TESTED (handler found) |
| SecurityScreen | تحديث | `local++` | NOT TESTED (handler found) |
| SecurityScreen | حذف | `vm.keys.deleteAllKeys(); vm.db.log("INFO", "security", "all API keys d` | NOT TESTED (handler found) |
| SecurityScreen | إلغاء | `confirmKeys = false` | NOT TESTED (handler found) |
| SettingsScreen | (?) | `` | MANUAL CHECK |
| SettingsScreen | تغيير الواجهة الافتراضية | `SettingsShortcuts.open(c.app, "home")` | NOT TESTED (handler found) |
| SettingsScreen | (?) | `` | MANUAL CHECK |
| SettingsScreen | (?) | `` | MANUAL CHECK |
| TasksScreen | إضافة | `if (newTodo.isNotBlank()) { vm.db.addTask(newTodo.trim(), null); newTo` | NOT TESTED (handler found) |
| TasksScreen | إعادة المحاولة | `vm.ask(r.provider ?: "auto", r.title); changed()` | NOT TESTED (handler found) |
| TasksScreen | حذف | `vm.db.deleteAgentTask(r.id); changed()` | NOT TESTED (handler found) |
| UsageScreen | (?) | `` | MANUAL CHECK |
| UsageScreen | (?) | `` | MANUAL CHECK |
| UsageScreen | حذف | `db.deleteBudget(b.id); local++` | NOT TESTED (handler found) |
| UsageScreen | (?) | `` | MANUAL CHECK |
| UsageScreen | (?) | `` | MANUAL CHECK |
| UsageScreen | (?) | `` | MANUAL CHECK |
| UsageScreen | حذف | `db.deletePrice(p.id); local++` | NOT TESTED (handler found) |
| UsageScreen | (?) | `` | MANUAL CHECK |
| UsageScreen | (?) | `` | MANUAL CHECK |
| VisionScreen | تشغيل الكاميرا | `start()` | NOT TESTED (handler found) |
| VisionScreen | تبديل الكاميرا | `ctl.beginSwitch()?.let { bind(it)` | NOT TESTED (handler found) |
| VisionScreen | (?) | `` | MANUAL CHECK |
| VisionScreen | إيقاف الكاميرا | `release("user")` | NOT TESTED (handler found) |
| VisionScreen | (?) | `` | MANUAL CHECK |
| VisionScreen | (?) | `confirmSend = true` | MANUAL CHECK |
| VisionScreen | إزالة اللقطة | `vm.clearImage()` | NOT TESTED (handler found) |
| VisionScreen | بدء الرؤية التفاعلية | `confirmLive = true` | NOT TESTED (handler found) |
| VisionScreen | إيقاف الرؤية التفاعلية | `policy.stop(); liveOn = false` | NOT TESTED (handler found) |
| VisionScreen | أرسل | `vm.askImage(question, p.config.id); confirmSend = false` | NOT TESTED (handler found) |
| VisionScreen | إلغاء | `confirmSend = false` | NOT TESTED (handler found) |
| VisionScreen | أوافق وابدأ | `if (policy.start(p.config.id)) { vm.noteLiveConsent(p.config.id); live` | NOT TESTED (handler found) |
| VisionScreen | إلغاء | `confirmLive = false` | NOT TESTED (handler found) |
| WorkspaceScreen | (?) | `folderPicker.launch(treeUri)` | MANUAL CHECK |
| WorkspaceScreen | (?) | `` | MANUAL CHECK |
| WorkspaceScreen | (?) | `` | MANUAL CHECK |
| WorkspaceScreen | (?) | `` | MANUAL CHECK |
| WorkspaceScreen | إلغاء | `createDialog = false` | NOT TESTED (handler found) |
| WorkspaceScreen | (?) | `` | MANUAL CHECK |
| WorkspaceScreen | (?) | `` | MANUAL CHECK |
| WorkspaceScreen | إغلاق | `selectedId = null` | NOT TESTED (handler found) |
| WorkspaceScreen | ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(cp.createdAt))} • ${cp.sizeBytes} بايت • ${cp.sha256.take(10)} | `restoreCandidate = cp; showCheckpoints = false` | NOT TESTED (handler found) |
| WorkspaceScreen | إغلاق | `showCheckpoints = false` | NOT TESTED (handler found) |
| WorkspaceScreen | (?) | `` | MANUAL CHECK |
| WorkspaceScreen | إلغاء | `proposal = null; notice = "أُلغي التغيير ولم يتغير الملف."` | NOT TESTED (handler found) |
| WorkspaceScreen | (?) | `` | MANUAL CHECK |
| WorkspaceScreen | إلغاء | `restoreCandidate = null` | NOT TESTED (handler found) |

Totals: 218 controls found — 136 with a handler found and not individually tested, 82 need a manual look. PASS: 0 individually; see the test list above for flows that were exercised. This table must be completed by pressing each button on the device.


## Update after the closing pass (code commit 8cf9531)
Controls now exercised by an automated test (emulator Compose tests on API 27/29/34 unless noted) — these are the only rows that may be called PASS:
| Screen | Control | Evidence | Status |
|---|---|---|---|
| Chat | إرسال (disabled when empty; enabled after typing; visible with keyboard) | ChatFlowUiTest | PASS (emulator) |
| Chat | 🎤 present | ChatFlowUiTest | PASS (shown); real mic NOT TESTED |
| Chat | خيارات ▼ (opens advanced, "جرّب الصوت" appears) | ChatFlowUiTest | PASS (emulator) |
| Chat | duplicate/blank send, failed text kept | ChatFlowUiTest (view model) + failed-text restore into the box | PASS (emulator) |
| Listening bar | تم / إلغاء / أعد المحاولة / حسنًا | ListeningBarUiTest (fake recognizer) | PASS (Mock) |
| Meeting room | تحديث المشاركين (shows local-refresh notice), بدء الاجتماع present, Dahrooga shown | ChatFlowUiTest | PASS (emulator) |
| Diagnostics | تحديث التقرير (shows time), التحقق من تحديث التطبيق (shows a result) | ChatFlowUiTest | PASS (emulator) |
| Navigation | 5 sections, every page reachable | NavTest (JVM) + existing UI tests via the real navigation | PASS |
| Screen share / Vision / Meetings list / Persona switch | earlier UI tests | PASS (emulator) |
Everything else in the table above remains NOT TESTED or MANUAL CHECK until pressed on a device. Meeting start/stop/interrupt/send and the model-provider-dependent flows were NOT exercised by any test (they need a provider); they are in the manual plan.


## Chat copy and safe links — verified on 2026-12-29 (commit 2e0c708)
| Screen | Control / behavior | Evidence | Status |
|---|---|---|---|
| Chat | Copy assistant response to Android clipboard | ChatFlowUiTest.assistantMessageCopyButtonCopiesTheFullMessageToAndroidClipboard | PASS (API 27/29/34; API 29 had one unrelated skip in suite) |
| Chat | Copy original user message to Android clipboard | ChatFlowUiTest.userMessageCopyButtonCopiesTheFullQuestionToAndroidClipboard | PASS (same run) |
| Chat | Activate a Markdown HTTP(S) link using accessibility action | ChatFlowUiTest.markdownHttpsLinkExposesAnAccessibleActionAndOpensTheExactSafeUrl | PASS (same run) |
| Chat | Tap within the rendered link glyph range only | ChatFlowUiTest.tappingTheVisibleLinkRangeOpensTheLink | PASS (same run) |
| Chat | HTTP(S) opens through Android chooser; unsafe schemes never launch an intent | ChatFlowUiTest.validLinkUsesAndroidViewChooser / unsafeSchemeDoesNotLaunchAnAndroidIntent | PASS (same run) |

These checks cover only the listed chat controls. The remaining controls in the 218-item inventory above are not thereby tested. The two dynamic copy actions are message-level controls and are not a re-count of the static screen inventory.
