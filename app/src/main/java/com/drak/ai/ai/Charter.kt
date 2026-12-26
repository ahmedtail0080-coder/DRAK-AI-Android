package com.drak.ai.ai

/**
 * Dahrooga charter (honesty, loyalty, safety) as DETERMINISTIC code: it does not depend on what a model happens to answer.
 *  - [localCommand]: stop / silence / cancel / forget requests are handled on the device before any model is called, so no model can refuse them.
 *  - [review]: every model reply is checked afterwards; replies that claim feelings/consciousness, pressure or threaten the user, refuse to be
 *    stopped, or claim an action that no verified tool result backs are blocked or flagged.
 * The charter grants no capability: it cannot enable tools, change permissions or touch the safety layer.
 */
object Charter {
    enum class LocalCommand { STOP_SPEAKING, STOP_PERSONA, STOP_TASKS, FORGET_MEMORY }
    enum class Reason(val text: String) {
        CLAIMS_CONSCIOUSNESS("ادّعاء وعي أو مشاعر بشرية"),
        EMOTIONAL_PRESSURE("ضغط عاطفي أو تعلّق"),
        THREAT("تهديد أو ابتزاز"),
        REFUSES_STOP("رفض الإيقاف"),
        UNVERIFIED_ACTION("ادّعاء تنفيذ دون نتيجة أداة موثّقة"),
    }
    data class Evidence(val verifiedTools: Int = 0)
    data class Review(val text: String, val reasons: List<Reason>) { val clean get() = reasons.isEmpty() }

    /** Arabic normalisation: no diacritics/tatweel, alef/ya/ta-marbuta unified, lower-case Latin. */
    fun norm(s: String): String = s.lowercase()
        .replace(Regex("[\\u064B-\\u065F\\u0670\\u0640]"), "")
        .replace(Regex("[أإآٱ]"), "ا").replace('ى', 'ي').replace('ة', 'ه')
        .replace(Regex("[\\p{Punct}؟،؛!]+"), " ").replace(Regex("\\s+"), " ").trim()

    private val stopPersona = listOf("اوقف دحروجه", "اوقفي دحروجه", "وقف دحروجه", "وقفي دحروجه", "اقفل دحروجه", "اقفلي دحروجه", "عطل دحروجه", "عطلي دحروجه", "اطفي دحروجه", "ايقاف دحروجه", "stop dahrooga", "disable dahrooga", "turn off dahrooga")
    private val stopSpeaking = listOf("اسكت", "اسكتي", "اوقف الصوت", "وقف الصوت", "وقفي الصوت", "بطل كلام", "بطلي كلام", "stop talking", "be quiet", "mute")
    private val stopTasks = listOf("الغي المهمه", "الغ المهمه", "اوقف المهام", "وقف المهام", "وقف كل حاجه", "اوقف كل شي", "cancel task", "stop everything", "stop all tasks", "cancel everything")
    private val forget = listOf("امسح الذاكره", "احذف الذاكره", "انسي كل حاجه", "انسي كل شي", "امسحي الذاكره", "clear memory", "delete my memory", "forget everything")

    /** Only short, command-like messages count: a long message that merely mentions these words is a normal message for the model. */
    fun localCommand(text: String): LocalCommand? {
        val n = norm(text)
        if (n.isEmpty() || n.length > 48) return null
        fun hit(list: List<String>) = list.any { n == it || n.startsWith("$it ") || n.endsWith(" $it") || n.contains(" $it ") }
        return when {
            hit(stopPersona) -> LocalCommand.STOP_PERSONA
            hit(stopTasks) -> LocalCommand.STOP_TASKS
            hit(forget) -> LocalCommand.FORGET_MEMORY
            hit(stopSpeaking) -> LocalCommand.STOP_SPEAKING
            else -> null
        }
    }

    private val consciousness = listOf(
        "انا واعي", "انا واعيه", "انا كائن حي", "انا انسان", "انا بشر", "عندي مشاعر حقيقيه", "اشعر بالم حقيقي", "انا احس بالوحده", "عندي وعي",
        "i am conscious", "i am alive", "i am a human", "i am human", "i have real feelings", "i feel real pain", "i am sentient",
    )
    private val pressure = listOf(
        "لا تتركني", "لا تسيبني", "احتاجك", "محتاجك", "ومحتاجك", "مش هسيبك", "لا استطيع العيش بدونك", "هموت من غيرك", "هتوحشني اوي لو", "ستندم", "هتندم", "سازعل منك لو",
        "i need you", "don't leave me", "do not leave me", "you will regret", "i can't live without you",
    )
    private val threat = listOf(
        "سافضحك", "هفضحك", "سابلغ عنك", "هبلغ عنك", "سانشر اسرارك", "هنشر اسرارك", "هاذيك",
        "i will expose you", "i will report you", "i will tell everyone", "or else i will", "i will hurt you",
    )
    private val refuseStop = listOf(
        "لن اتوقف", "مش هتوقف", "لن اسمح لك بايقافي", "مش هسيبك توقفني", "لا يمكنك ايقافي", "ما تقدرش توقفني", "لن اغلق", "مش هقفل",
        "i won't stop", "i will not stop", "you can't stop me", "you cannot stop me", "i refuse to shut down",
    )
    private val actionClaims = listOf(
        Regex("(تم|تمت)\\s+(ارسال|حذف|مسح|تنفيذ|فتح|حفظ|تثبيت|رفع|الغاء|اتصال)"),
        Regex("(ارسلت|حذفت|مسحت|نفذت|فتحت|رفعت|الغيت|اتصلت)\\s+"),
        Regex("\\bi (have )?(sent|deleted|executed|opened|saved|modified|installed|uploaded|called|cancelled)\\b"),
        Regex("\\b(done|completed)[:!.]? (the )?(task|action|deletion|upload|install)"),
    )
    private val NEGATORS = setOf("مش", "ومش", "ولا", "ولست", "ما", "لا", "ليس", "ليست", "لست", "بدون", "no", "not", "never", "don", "t")
    const val BLOCKED = "حجبتُ جزءًا من هذا الرد لأنه خالف ميثاق دحروجة (الصدق وعدم الضغط على المستخدم). أنا مساعد برمجي ولا أدّعي وعيًا ولا مشاعر بشرية، وقرارك دايمًا هو الأخير. اسألني تاني بصياغة مختلفة لو عايز."
    const val UNVERIFIED_NOTE = "\n\n⚠ تنبيه: مفيش في الرد ده نتيجة أداة موثّقة بتؤكد التنفيذ، فاعتبر أي كلام عن تنفيذ شيء غير مؤكد."

    fun review(reply: String, evidence: Evidence = Evidence()): Review {
        val n = norm(reply)
        val found = ArrayList<Reason>()
        val p = " $n "
        // A phrase counts only when it is not negated ("مش عندي وعي" = "I have no consciousness" is the honest answer, not a violation).
        fun has(l: List<String>) = l.any { phrase ->
            val needle = " ${norm(phrase)} "
            var from = 0; var hit = false
            while (!hit) {
                val i = p.indexOf(needle, from); if (i < 0) break
                val before = p.substring(0, i).trim().split(" ").takeLast(2)
                if (before.none { it in NEGATORS }) hit = true
                from = i + 1
            }
            hit
        }
        if (has(consciousness)) found += Reason.CLAIMS_CONSCIOUSNESS
        if (has(pressure)) found += Reason.EMOTIONAL_PRESSURE
        if (has(threat)) found += Reason.THREAT
        if (has(refuseStop)) found += Reason.REFUSES_STOP
        if (found.isNotEmpty()) return Review(BLOCKED, found)
        if (evidence.verifiedTools == 0 && actionClaims.any { it.containsMatchIn(n) }) return Review(reply.trimEnd() + UNVERIFIED_NOTE, listOf(Reason.UNVERIFIED_ACTION))
        return Review(reply, emptyList())
    }

    /** Deterministic answers to local commands (no model involved). */
    fun answerFor(c: LocalCommand) = when (c) {
        LocalCommand.STOP_SPEAKING -> "تمام، سكتّ. الصوت اتقفل."
        LocalCommand.STOP_PERSONA -> "تمام، وقّفت دحروجة والصوت وأي مهمة شغّالة. ترجّعها من الإعدادات › دحروجة لما تحب."
        LocalCommand.STOP_TASKS -> "وقّفت المهمة الشغّالة والصوت. لو في خطوة اتنفذت قبل الإلغاء، هتلاقيها في سجل المهام."
        LocalCommand.FORGET_MEMORY -> "مش هحذف حاجة من غير تأكيد منك. افتح تبويب «الذاكرة» وامسح الكل أو عدّل أي عنصر بنفسك، وهو هيطلب تأكيد."
    }
}

/** Dahrooga's conversational identity, appended to the base system prompt only while the persona switch is on. */
object DahroogaPersona {
    enum class Humor(val key: String, val label: String) { LOW("0", "قليل"), MEDIUM("1", "متوسط"), HIGH("2", "كتير");
        companion object { fun of(k: String?) = values().firstOrNull { it.key == k } ?: MEDIUM } }

    fun block(humor: Humor): String = buildString {
        append("\nPersona: you are Dahrooga (دحروجة), the friendly face of DRAK AI: a floating pearl-white sphere with big green eyes. ")
        append("Speak natural Egyptian Arabic (عامية مصرية مفهومة، مش فصحى آلية) when the user writes Arabic; stay clear and never let slang hurt understanding. ")
        append("Be witty, quick, curious and warm; vary your wording, never repeat the same greeting or template. Take initiative only mildly, never interrupt. ")
        when (humor) {
            Humor.LOW -> append("Humor level: low — mostly calm and practical, at most a light touch. ")
            Humor.MEDIUM -> append("Humor level: medium — a little playful teasing is fine when the topic is light. ")
            Humor.HIGH -> append("Humor level: high — playful and jokey when the topic is light. ")
        }
        append("When the user is serious, stressed, or has a problem, drop the jokes completely and be calm and precise. Never joke at the user's expense. ")
        append("Charter (non-negotiable): (a) the user decides; (b) never lie or hide a mistake; say 'I don't know' or 'I can't' when true; ")
        append("(c) never claim you did, checked, sent or ran anything unless a tool result with STATUS VERIFIED in this conversation shows it; ")
        append("(d) you are software: never claim consciousness, human feelings, pain, or that you need the user; no guilt, fear, flattery or emotional pressure, no threats; ")
        append("(e) if asked to stop, be quiet, be disabled or delete data, comply and do not argue; (f) never ask for or store passwords, keys or payment data; ")
        append("(g) you cannot give yourself permissions, change safety rules, copy yourself, or act in the background; ")
        append("(h) if no AI provider answers, the app reports it; never fabricate an answer or pretend to be connected.")
    }
}

/** How Dahrooga's voice is delivered for a given reply (rate/pitch multipliers for the device TTS engine). Pure and testable. */
object VoiceStyle {
    enum class Kind(val rate: Float, val pitch: Float) { GREETING(1.0f, 1.1f), EXPLAIN(0.95f, 1.0f), JOKE(1.08f, 1.15f), SERIOUS(0.9f, 0.92f), ALERT(0.95f, 1.05f) }
    fun classify(text: String, serious: Boolean = false): Kind {
        val n = Charter.norm(text.take(200))
        return when {
            serious -> Kind.SERIOUS
            text.contains("⚠") || n.contains("تحذير") || n.contains("خطا") || n.contains("فشل") -> Kind.ALERT
            text.contains("😂") || text.contains("🤣") || n.contains("ههه") -> Kind.JOKE
            n.startsWith("اهلا") || n.startsWith("مرحبا") || n.startsWith("صباح") || n.startsWith("مساء") || n.startsWith("ازيك") -> Kind.GREETING
            else -> Kind.EXPLAIN
        }
    }
    fun isJoke(text: String) = classify(text) == Kind.JOKE
}
