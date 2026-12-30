package com.drak.ai.meeting

import com.drak.ai.ai.AiProvider
import com.drak.ai.ai.Prompts
import com.drak.ai.ai.buildTurns
import com.drak.ai.model.Ids
import com.drak.ai.model.Message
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
    private val _statuses = MutableStateFlow<Map<String, PStatus>>(emptyMap())
    /** Real per-participant phase (queued / writing / speaking / done / failed) with real timestamps. */
    val statuses: StateFlow<Map<String, PStatus>> = _statuses.asStateFlow()
    private val _events = MutableStateFlow<List<RoomEvent>>(emptyList())
    /** Unified, ordered room log: messages, phase changes, voice, errors and owner actions. */
    val events: StateFlow<List<RoomEvent>> = _events.asStateFlow()
    private val eventSeq = AtomicLong(1)

    private fun event(kind: EventKind, participantId: String?, text: String, messageId: Long? = null) {
        val e = RoomEvent(eventSeq.getAndIncrement(), System.currentTimeMillis(), kind, participantId, text, messageId)
        _events.update { it + e }
    }

    private fun setPhase(id: String, phase: Phase, note: String? = null) {
        val now = System.currentTimeMillis()
        _statuses.update { m ->
            val old = m[id] ?: PStatus()
            m + (id to when (phase) {
                Phase.QUEUED -> PStatus(Phase.QUEUED, null, null, note)
                Phase.WRITING -> PStatus(Phase.WRITING, now, null, note)
                Phase.SPEAKING -> old.copy(phase = Phase.SPEAKING, note = note)
                Phase.DONE, Phase.FAILED -> old.copy(phase = phase, endedAt = now, startedAt = old.startedAt ?: now, note = note)
                Phase.IDLE -> PStatus(Phase.IDLE, old.startedAt, old.endedAt, note)
            })
        }
        event(EventKind.PHASE, id, "${phase.label}" + (note?.let { " — $it" } ?: ""))
    }

    /** A summary written by Dahrooga (a separate speaker, never fed back to the participants). */
    fun dahroogaNote(text: String) { if (text.isNotBlank()) event(EventKind.DAHROOGA, null, text.trim()) }

    private val _topic = MutableStateFlow("")
    val topic: StateFlow<String> = _topic.asStateFlow()
    private val _enabled = MutableStateFlow(currentParticipants.filter { !it.isManager }.associate { it.id to it.enabled })
    val enabledMap: StateFlow<Map<String, Boolean>> = _enabled.asStateFlow()

    /** Allow AIs to answer each other after the manager's message. */
    @Volatile var debate: Boolean = false
    /** Speak and listen with real audio. When false, messages pass as text. */
    @Volatile var voiceOn: Boolean = true

    private val ai get() = currentParticipants.filter { !it.isManager && _enabled.value[it.id] == true }

    fun setEnabled(id: String, on: Boolean) {
        if (currentParticipants.any { !it.isManager && it.id == id }) _enabled.update { it + (id to on) }
    }

    fun start(topic: String) {
        stop()
        _messages.value = emptyList()
        _statuses.value = emptyMap(); _events.value = emptyList()
        _topic.value = topic
        _running.value = true
        core?.begin("meeting-room", com.drak.ai.orb.CoreState.MEETING)
        meetingId = store?.createMeeting(topic) ?: -1
        system("بدأ الاجتماع. الموضوع: ${topic.ifBlank { "غير محدد" }}")
    }

    /** Manager message. [targets]=null → every enabled AI answers in turn (ask all). */
    fun managerSays(text: String, targets: List<String>? = null) {
        if (!_running.value || text.isBlank()) return
        interrupt()
        add(Message(ids.getAndIncrement(), Ids.MANAGER, "المدير", text.trim()))
        val order = (targets?.mapNotNull { t -> ai.firstOrNull { it.id == t } } ?: ai)
        if (order.isEmpty()) { system("لا يوجد نموذج مفعّل للرد."); return }
        order.forEach { setPhase(it.id, Phase.QUEUED) }
        _roundActive.value = true
        job = scope.launch {
            try { runRound(order) }
            finally { _roundActive.value = false; _speaking.value = null }
        }
    }

    /** Stop whoever is speaking now; the meeting stays open. */
    fun interrupt() {
        job?.cancel(); job = null; _speaking.value = null; _roundActive.value = false
        _statuses.value.filterValues { it.phase == Phase.QUEUED || it.phase == Phase.WRITING || it.phase == Phase.SPEAKING }.keys.forEach { setPhase(it, Phase.IDLE, "قوطع") }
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
        for (p in first) { if (!speak(p)) return; last = p }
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
        val provider = p.providerId?.let { currentProviders[it] } ?: run { system("لا يوجد مزود لـ ${p.displayName}."); return false }
        _speaking.value = p.id
        setPhase(p.id, Phase.WRITING)
        core?.begin("meeting", com.drak.ai.orb.CoreState.THINKING)
        try {
            val others = currentParticipants.filter { it.id != p.id && !it.isManager }
            val usageCtx = com.drak.ai.usage.UsageContext(meetingId = meetingId.takeIf { it >= 0 }?.toString(), onWarning = { w -> system("تنبيه ميزانية: $w") })
            val reply = kotlinx.coroutines.withContext(usageCtx) { provider.reply(Prompts.system(p, others, _topic.value), buildTurns(p, _messages.value)) }
            if (reply.isBlank()) { setPhase(p.id, Phase.FAILED, "رد فارغ"); system("${p.displayName} لم يرد."); return false }
            val recent = _messages.value.filter { !it.isSystem && it.speakerId != Ids.MANAGER }.takeLast(4).map { it.text }
            val msg = Message(ids.getAndIncrement(), p.id, p.displayName, reply)
            add(msg)
            if (Repetition.isRepeat(reply, recent)) {
                system("تم اكتشاف تكرار في كلام ${p.displayName}؛ أُوقف النقاش التلقائي.")
                return false
            }
            if (voiceOn && voice != null) {
                try {
                    core?.begin("meeting", com.drak.ai.orb.CoreState.SPEAKING)
                    setPhase(p.id, Phase.SPEAKING)
                    event(EventKind.VOICE, p.id, "بدأ الصوت")
                    val heard = voice.speakAndHear(reply, p.voice)
                    replace(msg.copy(heardText = heard))
                } catch (e: CancellationException) { throw e
                } catch (e: Exception) {
                    event(EventKind.ERROR, p.id, "فشل الصوت: ${e.message?.take(120)}")
                    system("فشل الصوت (${e.message?.take(120)}); تُمرَّر الرسالة نصيًا.")
                }
            }
            setPhase(p.id, Phase.DONE)
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            setPhase(p.id, Phase.FAILED, e.message?.take(120))
            event(EventKind.ERROR, p.id, e.message?.take(200) ?: "خطأ")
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
        event(when { m.isSystem -> EventKind.SYSTEM; m.speakerId == Ids.MANAGER -> EventKind.OWNER; else -> EventKind.MESSAGE },
            if (m.isSystem) null else m.speakerId, m.text, m.id)
        runCatching { store?.saveMessage(meetingId, m) }
    }

    private fun replace(m: Message) {
        _messages.update { l -> l.map { if (it.id == m.id) m else it } }
        runCatching { store?.saveMessage(meetingId, m) }
    }
}
