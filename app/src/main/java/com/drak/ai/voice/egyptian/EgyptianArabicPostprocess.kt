package com.drak.ai.voice.egyptian

/**
 * Word-level Cairene post-processing of raw eSpeak-NG `arz` IPA.
 *
 * Ported from the pinned reference `arz_frontend/postprocess.py`, steps 1-12 (`prepare_word`,
 * `finish_word`, `cairene_stress`). These are pure string rules with no data tables.
 *
 * Also ported: the article elision of `arz_frontend/sandhi.py` (rule 1, placement "host") inside one run.
 *
 * NOT ported here (so NOT covered by this object):
 *  - `arz_frontend/sandhi.py` construct state, numerals, walla and CC#C epenthesis,
 *  - `arz_frontend/pipeline.py` (contextual lexicon, gender, homographs, future, possessives, respellings),
 *  - `shorten_unstressed`.
 * Parity for a sentence must therefore be measured, not assumed; see EgyptianArabicPostprocessTest.
 */
object EgyptianArabicPostprocess {
    private const val V = "aeiouɑ"
    private const val MARKS = "ˈˌːˤ"
    private val vowels: Set<Char> = V.toSet()
    private val marks: Set<Char> = MARKS.toSet()

    private val langMark = Regex("\\((?:en|arz|[a-z-]{2,8})\\)")
    private val stripChars: Set<Char> = "ˤ̪()[]{}.ˈˌ˞̃ʰʲʷ".toSet()

    // Symbols the TTS inventory lacks, mapped onto the nearest phone (postprocess.py _STRAY).
    private val stray: Map<String, String> = mapOf(
        "aɪ" to "aj", "eɪ" to "eː", "oʊ" to "oː", "əʊ" to "oː", "aʊ" to "aw", "ɔɪ" to "oj", "ɪə" to "ija",
        "ə" to "a", "ɐ" to "a", "æ" to "a", "ʌ" to "a", "ɜ" to "e", "ɛ" to "e", "ɪ" to "i",
        "ɨ" to "i", "ʊ" to "u", "ɔ" to "o", "ɒ" to "o", "ø" to "e", "œ" to "e", "y" to "i",
        "ɚ" to "ar", "ᵻ" to "i", "ᵊ" to "", "θ" to "s", "ð" to "z", "ŋ" to "nɡ", "ɹ" to "r",
        "ɾ" to "r", "ɻ" to "r", "ʁ" to "ɣ", "χ" to "x", "ɫ" to "l", "ʤ" to "dʒ", "ʧ" to "tʃ",
        "ç" to "ʃ", "c" to "k", "g" to "ɡ", "ɟ" to "ɡ", "ʝ" to "j", "ɲ" to "nj", "ʎ" to "lj",
        "ɕ" to "ʃ", "ʂ" to "ʃ", "ʐ" to "ʒ", "ɖ" to "d", "ʈ" to "t", "β" to "b", "ɸ" to "f",
        "ʋ" to "w", "ɥ" to "w", "ɰ" to "w", "ʦ" to "ts", "ʣ" to "dz", "ʨ" to "tʃ", "ʥ" to "dʒ",
        "ɯ" to "u", "ɤ" to "o", "ʡ" to "ʔ", "ɦ" to "h", "ɧ" to "ʃ", "ɱ" to "m", "ɴ" to "n",
        "ɳ" to "n", "ɽ" to "r", "ʀ" to "r", "ᵝ" to "",
    )
    private val strayRe = Regex(
        stray.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) },
    )

    private val geminate = Regex("([^aeiouɑː])ː")
    private val triple = Regex("([^aeiouɑː])\\1\\1+")
    private val procliticHiatus = Regex("^([wblf]i|wu)(?=[aeiouɑ])")
    private val glide = Regex("(?<=[^aeiouɑːj])iː?(?=[aeiouɑ])")
    private val doubleVowel = Regex("([aeiouɑ])ː?\\1ː?")
    private val backPair = Regex("(?:ɑː?aː?|aː?ɑː?)")
    private val longVowel = Regex("([aeiouɑ])ː")
    private val procliticGlottal = Regex("^((?:li|wi|wu|bi|fi|ha|ʕa|ka)ʔ)ʔ")
    private val sylVowel = Regex("[aeiouɑ]ː?")

    /** Steps 1-6 on one raw eSpeak word (no spaces). */
    fun prepareWord(raw: String): String {
        var w = langMark.replace(raw, "").filterNot { it in stripChars }
        w = geminate.replace(w) { it.groupValues[1] + it.groupValues[1] }
        w = strayRe.replace(w) { stray.getValue(it.value) }
        w = geminate.replace(w) { it.groupValues[1] + it.groupValues[1] }
        w = w.replace("ːː", "ː")
        w = triple.replace(w) { it.groupValues[1] + it.groupValues[1] }
        w = procliticHiatus.replace(w) { it.groupValues[1] + "ʔ" }
        w = glide.replace(w, "j")
        w = backPair.replace(w, "ɑː")
        w = doubleVowel.replace(w) { it.groupValues[1] + "ː" }
        return w
    }

    /** Steps 7-11 on a prepared word. */
    fun finishWord(prepared: String): String {
        var w = oneLongVowel(prepared)
        w = shortenVcc(w)
        w = breakCcc(w)
        if (w.isNotEmpty() && w[0] in vowels) w = "ʔ$w"          // initial ʔ
        w = procliticGlottal.replace(w) { it.groupValues[1] }       // no ʔʔ after a proclitic
        return w
    }

    /** Step 12: one primary stress by the Cairene rule (postprocess.py `cairene_stress`). */
    fun caireneStress(word: String): String {
        val w = word.replace("ˈ", "").replace("ˌ", "")
        val nuclei = sylVowel.findAll(w).toList()
        val n = nuclei.size
        if (n == 0) return w

        fun consAfter(i: Int): Int {
            val start = nuclei[i].range.last + 1
            val end = if (i + 1 < n) nuclei[i + 1].range.first else w.length
            var c = 0
            for (k in start until end) if (w[k] !in marks) c++
            return c
        }

        fun weight(i: Int): Int {
            var wt = if (nuclei[i].value.endsWith("ː")) 1 else 0
            val c = consAfter(i)
            if (c >= 2 || (c == 1 && i == n - 1)) wt += 1
            return wt
        }

        val last = n - 1
        val k: Int = when {
            n == 1 -> 0
            (nuclei[last].value.endsWith("ː") && consAfter(last) >= 1) || consAfter(last) >= 2 -> last
            weight(last - 1) >= 1 -> last - 1
            else -> {
                var ref = -1
                for (i in last - 2 downTo 0) {
                    if (weight(i) >= 1) { ref = i; break }
                }
                if ((last - 1 - ref - 1) % 2 == 0) last - 1 else last - 2
            }
        }
        val pos = nuclei[k].range.first
        return w.substring(0, pos) + "ˈ" + w.substring(pos)
    }

    /**
     * One Arabic run: its surface text (needed for the article rule) and the raw eSpeak IPA, word by word.
     * Order, as in the reference pipeline: prepare -> finish (no stress yet) -> article elision
     * (sandhi.py rule 1, placement "host") -> stress last.
     * Throws IllegalArgumentException when the word counts differ; callers must treat that as unsupported.
     */
    fun runArabic(text: String, rawIpa: String): String {
        val texts = words(text)
        val raws = words(rawIpa)
        require(texts.size == raws.size) { "word count mismatch: ${texts.size} text vs ${raws.size} raw" }
        val ipa = raws.mapTo(ArrayList()) { finishWord(prepareWord(it)) }
        elideArticle(texts, ipa)
        return ipa.joinToString(" ") { caireneStress(it) }
    }

    private fun words(s: String): List<String> = s.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    private val vowelEnd = Regex("[aeiouɑ]ː?$")
    private val articleRe = Regex("^ʔ?[ie](l|([^aeiouɑː])\\2)(.*)$")
    private val waslRe = Regex("^[ie][^aeiouɑːˈˌʔ][^aeiouɑːˈˌ]")
    private val glottalBeforeVowel = Regex("^ʔ[ie]")
    private val harakat = Regex("[\u064B-\u0652]")

    /** sandhi.py `elide_article`, rule 1, placement "host", applied in place to one run. */
    private fun elideArticle(texts: List<String>, ipa: MutableList<String>) {
        for (i in 1 until ipa.size) {
            val u = ipa[i]
            val prev = ipa[i - 1]
            if (u.isEmpty() || prev.isEmpty()) continue
            if (!harakat.replace(texts[i], "").startsWith("ال")) continue
            if (!vowelEnd.containsMatchIn(prev)) {
                // after a consonant the article keeps its vowel but not the glottal of its hamzat al-wasl
                if (glottalBeforeVowel.containsMatchIn(u)) ipa[i] = u.substring(1)
                continue
            }
            val m = articleRe.find(u) ?: continue
            val rest0 = m.groupValues[3]
            if (rest0.isEmpty()) continue
            val doubled = m.groupValues[2]
            val cons = if (doubled.isEmpty()) "l" else doubled
            var rest = if (doubled.isEmpty()) rest0 else cons + rest0
            if (rest.isNotEmpty() && rest[0] in vowels && !waslRe.containsMatchIn(rest)) rest = "ʔ$rest"
            ipa[i] = cons + rest
        }
    }

    // step 7: keep only the last long vowel of the word
    private fun oneLongVowel(w: String): String {
        val longs = longVowel.findAll(w).toList()
        if (longs.size < 2) return w
        val out = StringBuilder()
        var last = 0
        for (m in longs.dropLast(1)) {
            out.append(w, last, m.groups[1]!!.range.last + 1)
            last = m.range.last + 1
        }
        out.append(w.substring(last))
        return out.toString()
    }

    // step 8: a long vowel before two consonants shortens, except eː/oː before unequal clusters
    private fun shortenVcc(w: String): String {
        fun isCons(ch: Char) = ch !in vowels && ch !in marks
        val out = StringBuilder()
        var i = 0
        val n = w.length
        while (i < n) {
            val ch = w[i]
            if (ch in vowels && i + 1 < n && w[i + 1] == 'ː') {
                val rest = w.substring(i + 2)
                var j = 0
                val cons = StringBuilder()
                while (j < rest.length && isCons(rest[j])) { cons.append(rest[j]); j++ }
                if (cons.length >= 2) {
                    if (j == rest.length && cons.length == 2 && cons[0] == cons[1]) {
                        out.append(ch).append('ː').append(cons[0])
                        i = n
                        continue
                    }
                    if ((ch == 'e' || ch == 'o') && cons[0] != cons[1]) {
                        out.append(ch).append('ː')
                        i += 2
                        continue
                    }
                    out.append(ch)
                    i += 2
                    continue
                }
            }
            out.append(ch)
            i++
        }
        return out.toString()
    }

    // step 9: no CCC inside a word; repair vowel u before -hu/-kum, a before -ha, else i
    private fun breakCcc(w: String): String {
        var run = ArrayList<Int>()
        for (k in w.indices) {
            val ch = w[k]
            if (ch in marks) continue
            if (ch in vowels) { run = ArrayList(); continue }
            run.add(k)
            if (run.size == 3) {
                val at = run[2]
                val rest = w.substring(at)
                val v = when {
                    rest.startsWith("hu") || rest.startsWith("kum") -> "u"
                    rest.startsWith("ha") -> "a"
                    else -> "i"
                }
                return breakCcc(w.substring(0, at) + v + w.substring(at))
            }
        }
        return w
    }
}
