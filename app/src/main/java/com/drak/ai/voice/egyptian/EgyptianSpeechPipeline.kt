package com.drak.ai.voice.egyptian

/**
 * Supplies IPA for one Arabic run. The pinned Egyptian reference uses the Cairene eSpeak-NG `arz`
 * voice (GPL-3.0). That engine is NOT bundled in the APK, so on a normal build the provider is
 * [NoArabicG2p] and Egyptian speech stays unavailable. Returning null means "cannot phonemize";
 * nothing here may guess an IPA string.
 */
fun interface EgyptianArabicG2p {
    fun arabicRunToIpa(run: String): String?
}

object NoArabicG2p : EgyptianArabicG2p {
    override fun arabicRunToIpa(run: String): String? = null
}

sealed interface EgyptianPipelineResult {
    data class Ready(val output: EgyptianFrontendOutput) : EgyptianPipelineResult
    data class Unsupported(val reason: String) : EgyptianPipelineResult
}

/**
 * Text → normalized phrases → Arabic/English runs → IPA → model symbols → token and stress IDs.
 * Mirrors the stages checked by the pinned Python golden (split_phrases, runs, tokenize_ipa, assemble).
 * English runs are reported as unsupported until the Dizione-to-IPA path is ported and verified.
 *
 * Invalid or empty G2P output is rejected here, before assemble(), because assemble() deliberately
 * requires at least one known checkpoint phone and throws when that model-input invariant is unmet.
 */
object EgyptianSpeechPipeline {
    fun prepare(text: String, g2p: EgyptianArabicG2p = NoArabicG2p): EgyptianPipelineResult {
        if (text.isBlank()) return EgyptianPipelineResult.Unsupported("النص فارغ")
        val phrases = EgyptianTextFrontend.splitPhrases(text)
        if (phrases.isEmpty()) {
            return EgyptianPipelineResult.Unsupported("النص لا يحتوي كلمات قابلة للنطق")
        }

        val phrasePhones = mutableListOf<EgyptianPhrasePhones>()
        for (phrase in phrases) {
            val words = mutableListOf<EgyptianIpaWord>()
            for (run in EgyptianTextFrontend.runs(phrase.text)) {
                when (run.kind) {
                    EgyptianRunKind.ARABIC -> {
                        val ipa = g2p.arabicRunToIpa(run.text)
                            ?: return EgyptianPipelineResult.Unsupported("G2P عربي مصري غير متاح في هذا البناء")
                        val ipaWords = EgyptianTextFrontend.tokenizeIpa(ipa)
                        if (ipaWords.isEmpty()) {
                            return EgyptianPipelineResult.Unsupported("G2P العربي لم ينتج نطقًا للكلمة")
                        }
                        val hasKnownPhone = ipaWords.any { word ->
                            word.phones.any { phone ->
                                val id = EgyptianSymbolInventory.idOf(phone.symbol)
                                id != null && id in 12 until EgyptianSymbolInventory.VOCAB_SIZE
                            }
                        }
                        if (!hasKnownPhone) {
                            return EgyptianPipelineResult.Unsupported(
                                "G2P العربي لم ينتج فونيمًا موجودًا في قاموس النموذج",
                            )
                        }
                        words += ipaWords
                    }
                    EgyptianRunKind.ENGLISH ->
                        return EgyptianPipelineResult.Unsupported("النطق الإنجليزي (Dizione) غير مربوط بعد بمسار Android")
                }
            }
            if (words.isEmpty()) {
                return EgyptianPipelineResult.Unsupported("لم يتم استخراج فونيمات من الجملة")
            }
            phrasePhones += EgyptianPhrasePhones(words, phrase.punctuation)
        }

        val output = EgyptianTextFrontend.assemble(phrasePhones)
        if (output.unknownPhones.isNotEmpty()) {
            return EgyptianPipelineResult.Unsupported("فونيمات غير معروفة: ${output.unknownPhones.joinToString(" ")}")
        }
        return EgyptianPipelineResult.Ready(output)
    }
}
