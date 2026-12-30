package com.drak.ai

import com.drak.ai.voice.egyptian.EgyptianArticlePrefix
import com.drak.ai.voice.egyptian.EgyptianIpaPhone
import com.drak.ai.voice.egyptian.EgyptianIpaWord
import com.drak.ai.voice.egyptian.EgyptianPhrase
import com.drak.ai.voice.egyptian.EgyptianPhrasePhones
import com.drak.ai.voice.egyptian.EgyptianRunKind
import com.drak.ai.voice.egyptian.EgyptianSymbolInventory
import com.drak.ai.voice.egyptian.EgyptianTextFrontend
import com.drak.ai.voice.egyptian.EgyptianTextRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class EgyptianTextFrontendTest {
    @Test fun normalizesUnicodeQuotesAndKeepsTatweelOnlyForTheEnglishArticle() {
        assertEquals("it's الـ meeting", EgyptianTextFrontend.normalize("it’s   الـ meeting"))
        assertEquals("اهلا بيك", EgyptianTextFrontend.normalize("اهلاـ بيك"))
    }

    @Test fun normalizesArabicIndicAndPersianDigitsBeforeNumberClassification() {
        assertEquals("بكرة الساعة 10 الصبح", EgyptianTextFrontend.normalize("بكرة الساعة ١٠ الصبح"))
        assertEquals("iPhone 15", EgyptianTextFrontend.normalize("iPhone ۱۵"))
        assertEquals(
            listOf(EgyptianTextRun(EgyptianRunKind.ARABIC, "بكرة الساعة 10 الصبح")),
            EgyptianTextFrontend.runs("بكرة الساعة ١٠ الصبح"),
        )
        assertEquals(
            listOf(EgyptianTextRun(EgyptianRunKind.ENGLISH, "iPhone 15")),
            EgyptianTextFrontend.runs("iPhone ١٥"),
        )
    }

    @Test fun protectsNumericSeparatorsUntilTheRunLanguageIsKnown() {
        val normalized = EgyptianTextFrontend.normalize("الرقم 2.5 الساعة 5:30")
        assertTrue(normalized.contains('\uE0A1'))
        assertTrue(normalized.contains('\uE0A3'))
        assertEquals(
            listOf(EgyptianTextRun(EgyptianRunKind.ARABIC, "الرقم 2.5 الساعة 5:30")),
            EgyptianTextFrontend.runs(normalized),
        )
    }

    @Test fun expandsEnglishDecimalPointAndPreservesArabicNumberPunctuation() {
        assertEquals(
            listOf(
                EgyptianTextRun(EgyptianRunKind.ENGLISH, "GPT 2 point 5"),
                EgyptianTextRun(EgyptianRunKind.ARABIC, "جنيه"),
            ),
            EgyptianTextFrontend.runs("GPT 2.5 جنيه"),
        )
        assertEquals(
            listOf(EgyptianTextRun(EgyptianRunKind.ARABIC, "2.5 جنيه")),
            EgyptianTextFrontend.runs("2.5 جنيه"),
        )
    }

    @Test fun splitsPhraseAtPausePunctuationAndKeepsFirstMarkOnly() {
        assertEquals(
            listOf(
                EgyptianPhrase("مرحبا", '،'),
                EgyptianPhrase("عالم", '!'),
                EgyptianPhrase("نعم", '.'),
            ),
            EgyptianTextFrontend.splitPhrases("مرحبا، عالم!! نعم."),
        )
    }

    @Test fun punctuationOnlyPrefixDoesNotCreateAnUtterance() {
        assertEquals(
            listOf(EgyptianPhrase("أهلا", '؟')),
            EgyptianTextFrontend.splitPhrases("؟!! أهلا؟"),
        )
    }

    @Test fun keepsEnglishNumbersWithThePreviousEnglishRunButArabicNumbersWithArabic() {
        assertEquals(
            listOf(EgyptianTextRun(EgyptianRunKind.ENGLISH, "iPhone 15")),
            EgyptianTextFrontend.runs("iPhone 15"),
        )
        assertEquals(
            listOf(EgyptianTextRun(EgyptianRunKind.ARABIC, "موعد 15 بكرة")),
            EgyptianTextFrontend.runs("موعد 15 بكرة"),
        )
    }

    @Test fun attachesEgyptianArticleToTheFollowingEnglishRun() {
        assertEquals(
            listOf(
                EgyptianTextRun(EgyptianRunKind.ENGLISH, "meeting", EgyptianArticlePrefix("", "ال")),
                EgyptianTextRun(EgyptianRunKind.ARABIC, "بتاع"),
                EgyptianTextRun(EgyptianRunKind.ENGLISH, "team", EgyptianArticlePrefix("", "ال")),
            ),
            EgyptianTextFrontend.runs("الـ meeting بتاع الـ team"),
        )
    }

    @Test fun mergesFollowingEnglishWordsIntoOneArticleRun() {
        assertEquals(
            listOf(EgyptianTextRun(EgyptianRunKind.ENGLISH, "AI model", EgyptianArticlePrefix("", "ال"))),
            EgyptianTextFrontend.runs("الـ AI model"),
        )
        assertEquals(
            listOf(EgyptianTextRun(EgyptianRunKind.ENGLISH, "web page", EgyptianArticlePrefix("و", "ال"))),
            EgyptianTextFrontend.runs("والـ web page"),
        )
    }

    @Test fun attachesConjunctionAndPrepositionToEnglishArticle() {
        assertEquals(
            listOf(EgyptianTextRun(EgyptianRunKind.ENGLISH, "email", EgyptianArticlePrefix("ب", "ال"))),
            EgyptianTextFrontend.runs("بالـ email"),
        )
        assertEquals(
            listOf(EgyptianTextRun(EgyptianRunKind.ENGLISH, "app", EgyptianArticlePrefix("و", "ال"))),
            EgyptianTextFrontend.runs("والـ app"),
        )
    }

    @Test fun articleBeforeArabicStaysInTheArabicRun() {
        assertEquals(
            listOf(EgyptianTextRun(EgyptianRunKind.ARABIC, "والكتاب")),
            EgyptianTextFrontend.runs("والـ كتاب"),
        )
    }

    @Test fun preservesLamLamArticleBeforeArabicDuringRunNormalization() {
        assertEquals(
            listOf(EgyptianTextRun(EgyptianRunKind.ARABIC, "للكتاب")),
            EgyptianTextFrontend.runs("للـ كتاب"),
        )
    }

    @Test fun turnsEnglishHyphensAndInternalDotsIntoSpokenWords() {
        assertEquals(
            listOf(EgyptianTextRun(EgyptianRunKind.ENGLISH, "check in Node dot js")),
            EgyptianTextFrontend.runs("check-in Node.js"),
        )
    }

    @Test fun articleAssimilatesToEnglishCoronalOnset() {
        assertEquals(
            listOf(
                EgyptianIpaPhone("ʔ", optional = true),
                EgyptianIpaPhone("i"),
                EgyptianIpaPhone("t"),
            ),
            EgyptianTextFrontend.englishArticlePhones(
                EgyptianArticlePrefix("", "ال"), firstPhone = "t", phraseInitial = true,
            ),
        )
    }

    @Test fun articleUsesLateralBeforeNonCoronalOnsetAndOptionalVowelInsidePhrase() {
        assertEquals(
            listOf(EgyptianIpaPhone("i", optional = true), EgyptianIpaPhone("l")),
            EgyptianTextFrontend.englishArticlePhones(
                EgyptianArticlePrefix("", "ال"), firstPhone = "m", phraseInitial = false,
            ),
        )
    }

    @Test fun barePrefixAndLamLamArticleHaveTheirReferencePronunciations() {
        assertEquals(
            listOf(EgyptianIpaPhone("b"), EgyptianIpaPhone("i")),
            EgyptianTextFrontend.englishArticlePhones(
                EgyptianArticlePrefix("ب", ""), firstPhone = "p", phraseInitial = true,
            ),
        )
        assertEquals(
            listOf(EgyptianIpaPhone("l"), EgyptianIpaPhone("i"), EgyptianIpaPhone("t")),
            EgyptianTextFrontend.englishArticlePhones(
                EgyptianArticlePrefix("", "لل"), firstPhone = "t", phraseInitial = true,
            ),
        )
    }

    @Test fun tokenizeIpaAttachesStressToTheNextVowelAndDuplicatesGeminateConsonants() {
        assertEquals(
            listOf(EgyptianIpaWord(listOf(
                EgyptianIpaPhone("b"),
                EgyptianIpaPhone("aː", stress = 1),
                EgyptianIpaPhone("t"),
                EgyptianIpaPhone("t"),
            ))),
            EgyptianTextFrontend.tokenizeIpa("bˈaːtː"),
        )
    }

    @Test fun tokenizeIpaMatchesEveryMultiCodePointCheckpointPhoneAsOneSymbol() {
        val compositePhones = EgyptianSymbolInventory.symbols.withIndex()
            .filter { it.index >= 12 && it.value.codePointCount(0, it.value.length) > 1 }
        assertTrue("The checkpoint must contain composite IPA phones", compositePhones.isNotEmpty())

        compositePhones.forEach { (id, symbol) ->
            assertEquals(
                "Composite phone '$symbol' (checkpoint ID $id) must stay intact",
                listOf(EgyptianIpaWord(listOf(EgyptianIpaPhone(symbol)))),
                EgyptianTextFrontend.tokenizeIpa(symbol),
            )
        }
    }

    @Test fun tokenizeIpaKeepsAffricatesIntactAndDuplicatesLongConsonants() {
        assertEquals(
            listOf(EgyptianIpaWord(listOf(
                EgyptianIpaPhone("tʃ"),
                EgyptianIpaPhone("tʃ"),
                EgyptianIpaPhone("dʒ"),
                EgyptianIpaPhone("dʒ"),
            ))),
            EgyptianTextFrontend.tokenizeIpa("tʃːdʒː"),
        )
    }

    @Test fun tokenizeIpaMovesStressAcrossConsonantsToTheNextCompositeVowel() {
        assertEquals(
            listOf(EgyptianIpaWord(listOf(
                EgyptianIpaPhone("tʃ"),
                EgyptianIpaPhone("eɪ", stress = 1),
                EgyptianIpaPhone("dʒ"),
            ))),
            EgyptianTextFrontend.tokenizeIpa("ˈtʃeɪdʒ"),
        )
        assertEquals(
            listOf(EgyptianIpaWord(listOf(EgyptianIpaPhone("aɪ", stress = 2)))),
            EgyptianTextFrontend.tokenizeIpa("ˌaɪ"),
        )
    }

    @Test fun tokenizeIpaKeepsUnknownBaseAndCombiningDiacriticTogether() {
        assertEquals(
            listOf(EgyptianIpaWord(listOf(EgyptianIpaPhone("a\u0303")))),
            EgyptianTextFrontend.tokenizeIpa("a\u0303"),
        )
    }

    @Test fun tokenizeIpaPreservesSecondaryStressAndUnknownPhonesForExplicitMapping() {
        assertEquals(
            listOf(EgyptianIpaWord(listOf(
                EgyptianIpaPhone("a", stress = 2),
                EgyptianIpaPhone("ɡ"),
                EgyptianIpaPhone("ʘ"),
            ))),
            EgyptianTextFrontend.tokenizeIpa("ˌaɡʘ"),
        )
    }

    @Test fun assembleBuildsBosWordBoundariesPunctuationAndEos() {
        val result = EgyptianTextFrontend.assemble(
            listOf(EgyptianPhrasePhones(
                words = listOf(
                    EgyptianIpaWord(listOf(EgyptianIpaPhone("b"), EgyptianIpaPhone("a", 1))),
                    EgyptianIpaWord(listOf(EgyptianIpaPhone("t"))),
                ),
                punctuation = '؟',
            )),
        )
        assertEquals(listOf("<bos>", "b", "a", "<sp>", "t", "?", "<eos>"), result.symbols)
        assertEquals(listOf(1L, 12L, 44L, 3L, 13L, 7L, 2L), result.tokenIds)
        assertEquals(listOf(0L, 0L, 1L, 0L, 0L, 0L, 0L), result.stressIds)
        assertTrue(result.unknownPhones.isEmpty())
    }

    @Test fun unknownIpaMapsToUnkAndIsReportedWithoutHidingKnownPhones() {
        val result = EgyptianTextFrontend.assemble(
            listOf(EgyptianPhrasePhones(listOf(EgyptianIpaWord(
                listOf(EgyptianIpaPhone("b"), EgyptianIpaPhone("ʘ")),
            )))),
        )
        assertEquals(listOf("<bos>", "b", "<unk>", "<eos>"), result.symbols)
        assertEquals(listOf("ʘ"), result.unknownPhones)
        assertEquals(4L, result.tokenIds[2])
    }

    @Test fun assemblyPreservesOptionalTokenFlagsAndRequiresOneKnownPhone() {
        val result = EgyptianTextFrontend.assemble(
            listOf(EgyptianPhrasePhones(listOf(EgyptianIpaWord(
                listOf(EgyptianIpaPhone("ʔ", optional = true), EgyptianIpaPhone("i")),
            )))),
        )
        assertEquals(listOf(false, true, false, false), result.optionalFlags)
        assertThrows(IllegalArgumentException::class.java) {
            EgyptianTextFrontend.assemble(
                listOf(EgyptianPhrasePhones(listOf(EgyptianIpaWord(
                    listOf(EgyptianIpaPhone("ʘ")),
                )))),
            )
        }
    }
}
