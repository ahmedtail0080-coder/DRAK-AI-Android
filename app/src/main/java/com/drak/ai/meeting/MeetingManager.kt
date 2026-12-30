package com.drak.ai.meeting

import com.drak.ai.ai.AiProvider
import com.drak.ai.ai.Prompts
import com.drak.ai.ai.buildTurns
import com.drak.ai.model.Ids
import com.drak.ai.model.Message
import com.drak.ai.model.ImagePart
import com.drak.ai.model.MeetingDocumentPart
import com.drak.ai.model.Participant
import com.drak.ai.voice.VoiceChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

interface MeetingStore {
    fun createMeeting(topic: String): Long
    fun saveMessage(meetingId: Long, m: Message)
    fun saveEvent(meetingId: Long, event: RoomEvent) {}
    fun listRoomMeetings(limit: Int = 40): List<RoomMeetingSummary> = emptyList()
    fun loadRoomEvents(meetingId: Long, limit: Int = ROOM_LOG_LIMIT): List<RoomEvent> = emptyList()
}

/** Detects near-duplicate replies to stop AI-to-AI loops. */
object Repetition {
    private fun words(s: String) =
        s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 }.toSet()

    fun similarity(a: String, b: String): Double {
        val x = words(a); val y = words(b)
        if (x.isEmpty() || y.isEmpty()) return 0.0
        return x.intersect(y).size.toDouble() / x.union(y).size
    }

    fun isRepeat(candidate: String, recent: List<String>, threshold: Double = 0.8) =
        recent.any { similarity(candidate, it) >= threshold }
}

/** Live state emitted by the real meeting engine; THINKING and SPEAKING are never inferred from elapsed time. */
enum class MeetingMemberActivity {
    READY, WAITING, THINKING, SPEAKING, DONE, FAILED, STOPPED, DISABLED,
}

class MeetingManager(
    private val scope: CoroutineScope,
    participants: List<Participant>,
    providers: Map<String, AiProvider>,
    private val voice: VoiceChannel?,
    private val store: MeetingStore?,
    private val maxAutoTurns: Int = 6,
    private val core: com.drak.ai.orb.CoreController? = null,
) {
    // Replaceable provider directory: custom providers can join while the room is idle.
    @Volatile private var currentParticipants: List<Participant> = participants.toList()
    @Volatile private var currentProviders: Map<String, AiProvider> = providers.toMap()
    val participants: List<Participant> get() = currentParticipants

    /** Refresh the room roster only while idle; preserve user selections without re-enabling unavailable providers. */
    fun updateDirectory(nextParticipants: List<Participant>, nextProviders: Map<String, AiProvider>): Boolean {
        if (_running.value) return false
        if (nextParticipants.count { it.isManager } != 1) return false
        if (nextParticipants.map { it.id }.toSet().size != nextParticipants.size) return false
        nextParticipants.filterNot { it.isManager }.forEach { participant ->
            val providerId = participant.providerId ?: return false
            if (providerId !in nextProviders) return false
        }
        val previous = _enabled.value
        currentProviders = nextProviders.toMap()
        currentParticipants = nextParticipants.toList()
        _enabled.value = currentParticipants.filter { !it.isManager }.associate { participant ->
            participant.id to (participant.enabled && (previous[participant.id] ?: participant.enabled))
        }
        _memberActivity.value = currentParticipants.filterNot { it.isManager }.associate { participant ->
            participant.id to if (_enabled.value[participant.id] == true) MeetingMemberActivity.READY else MeetingMemberActivity.DISABLED
        }
        return true
    }

    private val ids = AtomicLong(1)
    private var meetingId: Long = -1
    private var job: Job? = null

    private val _messages = MutableStateFlow<List<Message>>(emptyList())
    val messages: StateFlow<List<Message>> = _messages.asStateFlow()
    private val _speaking = MutableStateFlow<String?>(null)
    val speaking: StateFlow<String?> = _speaking.asStateFlow()
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()
    private val _roundActive = MutableStateFlow(false)
    /** True while the current user prompt is being answered by the selected meeting participants. */
    val roundActive: StateFlow<Boolean> = _roundActive.asStateFlow()
    private val _topic = MutableStateFlow("")
    val topic: StateFlow<String> = _topic.asStateFlow()
    private val _enabled = MutableStateFlow(currentParticipants.filter { !it.isManager }.associate { it.id to it.enabled })
    val enabledMap: StateFlow<Map<String, Boolean>> = _enabled.asStateFlow()
    private val _memberActivity = MutableStateFlow(
        currentParticipants.filterNot { it.isManager }.associate {
            it.id to if (it.enabled) MeetingMemberActivity.READY else MeetingMemberActivity.DISABLED
        }
    )
    val memberActivity: StateFlow<Map<String, MeetingMemberActivity>> = _memberActivity.asStateFlow()

    private val _events = MutableStateFlow<List<RoomEvent>>(emptyList())
    /** Unified ordered log of the live meeting (messages, participant state changes, voice). */
    val events: StateFlow<List<RoomEvent>> = _events.asStateFlow()
    private val _turnTimes = MutableStateFlow<Map<String, TurnTimes>>(emptyMap())
    val turnTimes: StateFlow<Map<String, TurnTimes>> = _turnTimes.asStateFlow()
    private val eventSeq = AtomicLong(1)

    private fun record(kind: RoomEventKind, participantId: String?, text: String, messageId: Long? = null) {
        val event = RoomEvent(eventSeq.getAndIncrement(), System.currentTimeMillis(), kind, participantId, text, messageId)
        _events.update { (it + event).takeLast(ROOM_LOG_LIMIT) }
        if (meetingId >= 0L) runCatching { store?.saveEvent(meetingId, event) }
    }

    /** Every live state change goes through here so the log and the turn times cannot drift from what the cards show. */
    private fun transition(change: (Map<String, MeetingMemberActivity>) -> Map<String, MeetingMemberActivity>) {
        var before: Map<String, MeetingMemberActivity>
        var after: Map<String, MeetingMemberActivity>
        do {
            before = _memberActivity.value
            after = change(before)
        } while (!_memberActivity.compareAndSet(before, after))
        after.forEach { (id, state) ->
            if (before[id] == state) return@forEach
            val now = System.currentTimeMillis()
            _turnTimes.update { times ->
                val old = times[id] ?: TurnTimes()
                when (state) {
                    MeetingMemberActivity.WAITING -> times - id
                    MeetingMemberActivity.THINKING -> times + (id to TurnTimes(now))
                    MeetingMemberActivity.DONE, MeetingMemberActivity.FAILED, MeetingMemberActivity.STOPPED ->
                        if (old.startedAt != null && old.endedAt == null) times + (id to old.copy(endedAt = now)) else times
                    else -> times
                }
            }
            record(RoomEventKind.STATE, id, state.logLabel())
        }
    }

    private fun setMemberActivity(id: String, activity: MeetingMemberActivity) = transition { it + (id to activity) }

    /** Allow AIs to answer each other after the manager's message. */
    @Volatile var debate: Boolean = false
    /** Speak and listen with real audio. When false, messages pass as text. */
    @Volatile var voiceOn: Boolean = true
    @Volatile var voiceVolume: Float = 0.85f
        set(value) {
            field = value.coerceIn(0f, 1f)
            voice?.setPlaybackVolume(field)
        }

    private val ai get() = currentParticipants.filter { !it.isManager && _enabled.value[it.id] == true }

    fun setEnabled(id: String, on: Boolean) {
        if (currentParticipants.any { !it.isManager && it.id == id }) {
            _enabled.update { it + (id to on) }
            setMemberActivity(id, if (on) MeetingMemberActivity.READY else MeetingMemberActivity.DISABLED)
        }
    }

    fun start(topic: String) {
        stop()
        _messages.value = emptyList()
        _events.value = emptyList()
        _turnTimes.value = emptyMap()
        _memberActivity.value = currentParticipants.filterNot { it.isManager }.associate { participant ->
            participant.id to if (_enabled.value[participant.id] == true) MeetingMemberActivity.READY else MeetingMemberActivity.DISABLED
        }
        _topic.value = topic
        _running.value = true
        core?.begin("meeting-room", com.drak.ai.orb.CoreState.MEETING)
        meetingId = store?.createMeeting(topic) ?: -1
        system("بدأ الاجتماع. الموضوع: ${topic.ifBlank { "غير محدد" }}")
    }

    /** Manager message. [targets]=null → every enabled AI answers in turn (ask all). */
    fun managerSays(
        text: String,
        targets: List<String>? = null,
        images: List<ImagePart> = emptyList(),
        document: MeetingDocumentPart? = null,
    ) {
        if (!_running.value || text.isBlank()) return
        interrupt()
        add(Message(ids.getAndIncrement(), Ids.MANAGER, "المدير", text.trim(), images = images, document = document))
        val order = (targets?.mapNotNull { t -> ai.firstOrNull { it.id == t } } ?: ai)
        if (order.isEmpty()) {
            expireTransientAttachments("لم يوجد مشارك مفعّل لمعالجة المرفق.")
            system("لا يوجد نموذج مفعّل للرد.")
            return
        }
        val selected = order.mapTo(HashSet()) { it.id }
        transition { current ->
            currentParticipants.filterNot { it.isManager }.associate { participant ->
                participant.id to when {
                    _enabled.value[participant.id] != true -> MeetingMemberActivity.DISABLED
                    participant.id in selected -> MeetingMemberActivity.WAITING
                    else -> current[participant.id]?.takeIf { it == MeetingMemberActivity.SPEAKING || it == MeetingMemberActivity.THINKING } ?: MeetingMemberActivity.READY
                }
            }
        }
        _roundActive.value = true
        job = scope.launch {
            try { runRound(order) }
            finally {
                _roundActive.value = false
                _speaking.value = null
                expireTransientAttachments("انتهت محاولة معالجة المرفقات؛ حُذفت بياناتها المؤقتة ولم تُحفظ في سجل الاجتماع.")
            }
        }
    }

    /** Stop whoever is active; in-flight participants receive an explicit STOPPED state. */
    fun interrupt() {
        job?.cancel()
        job = null
        transition { current ->
            current.mapValues { (_, state) ->
                if (state == MeetingMemberActivity.WAITING || state == MeetingMemberActivity.THINKING || state == MeetingMemberActivity.SPEAKING)
                    MeetingMemberActivity.STOPPED else state
            }
        }
        _speaking.value = null
        _roundActive.value = false
        expireTransientAttachments("أُوقفت الجولة؛ حُذفت بيانات المرفقات المؤقتة من ذاكرة الاجتماع.")
    }

    /** Remove image/document payloads once the live round no longer needs them. The DB only stores text metadata. */
    private fun expireTransientAttachments(note: String) {
        var removed = false
        _messages.update { messages ->
            messages.map { message ->
                if (message.images.isNotEmpty() || message.document != null) {
                    removed = true
                    message.copy(images = emptyList(), document = null)
                } else message
            }
        }
        if (removed) system(note)
    }

    fun stop() {
        interrupt()
        if (_running.value) system("انتهى الاجتماع.")
        _running.value = false
        core?.end("meeting-room")
    }

    /** Manager's final decision, stored in the log. */
    fun approve(text: String) {
        if (!_running.value || text.isBlank()) return
        interrupt()
        add(Message(ids.getAndIncrement(), Ids.MANAGER, "المدير", "✔ القرار النهائي: ${text.trim()}"))
    }

    private suspend fun runRound(first: List<Participant>) {
        var last: Participant? = null
        for ((index, participant) in first.withIndex()) {
            if (!speak(participant)) {
                // Do not leave later members showing "waiting" after this round has actually stopped.
                first.drop(index + 1).forEach { pending ->
                    if (_memberActivity.value[pending.id] == MeetingMemberActivity.WAITING)
                        setMemberActivity(pending.id, MeetingMemberActivity.STOPPED)
                }
                return
            }
            last = participant
        }
        var turns = 0
        while (debate && turns < maxAutoTurns) {
            val next = nextAfter(last) ?: break
            if (!speak(next)) return
            last = next; turns++
        }
        if (debate && turns >= maxAutoTurns) system("توقف النقاش التلقائي بعد $maxAutoTurns أدوار. أعطِ توجيهًا للمتابعة.")
    }

    private fun nextAfter(last: Participant?): Participant? {
        val list = ai
        if (list.size < 2) return null
        val i = list.indexOfFirst { it.id == last?.id }
        return list[(i + 1) % list.size]
    }

    /** @return false if the round must halt. */
    private suspend fun speak(p: Participant): Boolean {
        val provider = p.providerId?.let { currentProviders[it] } ?: run {
            setMemberActivity(p.id, MeetingMemberActivity.FAILED)
            system("لا يوجد مزود لـ ${p.displayName}.")
            return false
        }
        _speaking.value = p.id
        setMemberActivity(p.id, MeetingMemberActivity.THINKING)
        core?.begin("meeting", com.drak.ai.orb.CoreState.THINKING)
        try {
            val others = currentParticipants.filter { it.id != p.id && !it.isManager }
            val usageCtx = com.drak.ai.usage.UsageContext(meetingId = meetingId.takeIf { it >= 0 }?.toString(), onWarning = { w -> system("تنبيه ميزانية: $w") })
            val reply = kotlinx.coroutines.withContext(usageCtx) { provider.reply(Prompts.system(p, others, _topic.value), buildTurns(p, _messages.value)) }
            if (reply.isBlank()) {
                setMemberActivity(p.id, MeetingMemberActivity.FAILED)
                system("${p.displayName} لم يرد.")
                return false
            }
            val recent = _messages.value.filter { !it.isSystem && it.speakerId != Ids.MANAGER }.takeLast(4).map { it.text }
            val msg = Message(ids.getAndIncrement(), p.id, p.displayName, reply)
            add(msg)
            if (Repetition.isRepeat(reply, recent)) {
                setMemberActivity(p.id, MeetingMemberActivity.DONE)
                system("تم اكتشاف تكرار في كلام ${p.displayName}؛ أُوقف النقاش التلقائي.")
                return false
            }
            if (voiceOn && voice != null) {
                try {
                    setMemberActivity(p.id, MeetingMemberActivity.SPEAKING)
                    core?.begin("meeting", com.drak.ai.orb.CoreState.SPEAKING)
                    val heard = voice.speakAndHear(reply, p.voice)
                    replace(msg.copy(heardText = heard))
                    record(RoomEventKind.VOICE, p.id, "انتهى تشغيل صوت الرد", msg.id)
                } catch (e: CancellationException) { throw e
                } catch (e: Exception) {
                    record(RoomEventKind.VOICE, p.id, "تعذّر الصوت", msg.id)
                    system("فشل الصوت (${e.message?.take(120)}); تُمرَّر الرسالة نصيًا.")
                }
            }
            setMemberActivity(p.id, MeetingMemberActivity.DONE)
            return true
        } catch (e: CancellationException) {
            if (_memberActivity.value[p.id] == MeetingMemberActivity.THINKING || _memberActivity.value[p.id] == MeetingMemberActivity.SPEAKING)
                setMemberActivity(p.id, MeetingMemberActivity.STOPPED)
            throw e
        } catch (e: Exception) {
            setMemberActivity(p.id, MeetingMemberActivity.FAILED)
            system("خطأ من ${p.displayName}: ${e.message?.take(200)}")
            core?.error("meeting")
            return false
        } finally {
            _speaking.value = null
            core?.end("meeting")
        }
    }

    private fun system(text: String) =
        add(Message(ids.getAndIncrement(), "system", "النظام", text, isSystem = true))

    private fun add(m: Message) {
        _messages.update { it + m }
        record(
            when { m.isSystem -> RoomEventKind.SYSTEM; m.speakerId == Ids.MANAGER -> RoomEventKind.OWNER; else -> RoomEventKind.REPLY },
            if (m.isSystem || m.speakerId == Ids.MANAGER) null else m.speakerId, m.text, m.id,
        )
        runCatching { store?.saveMessage(meetingId, m) }
    }

    private fun replace(m: Message) {
        _messages.update { l -> l.map { if (it.id == m.id) m else it } }
        runCatching { store?.saveMessage(meetingId, m) }
    }
}
