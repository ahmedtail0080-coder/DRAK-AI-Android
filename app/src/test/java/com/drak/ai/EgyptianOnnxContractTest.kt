package com.drak.ai

import com.drak.ai.voice.egyptian.EgyptianOnnxContract
import com.drak.ai.voice.egyptian.EgyptianSymbolInventory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EgyptianOnnxContractTest {
    @Test fun inventoryHasExactly84UniqueAppendOnlySymbols() {
        assertEquals(84, EgyptianSymbolInventory.symbols.size)
        assertEquals(84, EgyptianSymbolInventory.symbols.toSet().size)
        assertEquals("<pad>", EgyptianSymbolInventory.symbolOf(0))
        assertEquals("<bos>", EgyptianSymbolInventory.symbolOf(1))
        assertEquals("<eos>", EgyptianSymbolInventory.symbolOf(2))
        assertEquals("<sp>", EgyptianSymbolInventory.symbolOf(3))
        assertEquals("<unk>", EgyptianSymbolInventory.symbolOf(4))
        assertEquals("b", EgyptianSymbolInventory.symbolOf(12))
        assertEquals("n̩", EgyptianSymbolInventory.symbolOf(83))
        assertNull(EgyptianSymbolInventory.symbolOf(84))
    }

    @Test fun symbolsRoundTripToTheirExactCheckpointIds() {
        EgyptianSymbolInventory.symbols.forEachIndexed { expectedId, symbol ->
            assertEquals(expectedId, EgyptianSymbolInventory.idOf(symbol))
            assertEquals(symbol, EgyptianSymbolInventory.symbolOf(expectedId))
        }
        assertNull(EgyptianSymbolInventory.idOf("not-a-model-phone"))
    }

    @Test fun recognizesPhoneIdsButNotPunctuationOrOrdinarySpecialTokens() {
        assertTrue(EgyptianSymbolInventory.isPhoneId(EgyptianSymbolInventory.UNKNOWN_ID))
        assertTrue(EgyptianSymbolInventory.isPhoneId(12))
        assertTrue(EgyptianSymbolInventory.isPhoneId(83))
        assertFalse(EgyptianSymbolInventory.isPhoneId(0))
        assertFalse(EgyptianSymbolInventory.isPhoneId(3))
        assertFalse(EgyptianSymbolInventory.isPhoneId(5))
        assertFalse(EgyptianSymbolInventory.isPhoneId(11))
    }

    @Test fun speakerIndexesMatchTheCheckpointConfigOrder() {
        assertEquals(0L, EgyptianOnnxContract.Voice.MALE.onnxIndex)
        assertEquals(1L, EgyptianOnnxContract.Voice.FEMALE.onnxIndex)
        assertEquals(24_000, EgyptianOnnxContract.SAMPLE_RATE_HZ)
        assertEquals(17, EgyptianOnnxContract.ONNX_OPSET)
    }

    @Test fun acceptsWellFormedSingleUtteranceInputs() {
        EgyptianOnnxContract.validateInputs(
            tokenIds = longArrayOf(1, 12, 46, 2),
            stressIds = longArrayOf(0, 1, 0, 0),
            voice = EgyptianOnnxContract.Voice.FEMALE,
            speed = 1.0f,
        )
    }

    @Test fun rejectsMisalignedStressAndMissingBoundaryTokens() {
        assertThrows(IllegalArgumentException::class.java) {
            EgyptianOnnxContract.validateInputs(
                longArrayOf(1, 12, 2), longArrayOf(0, 1),
                EgyptianOnnxContract.Voice.MALE, 1.0f
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            EgyptianOnnxContract.validateInputs(
                longArrayOf(12, 2), longArrayOf(0, 0),
                EgyptianOnnxContract.Voice.MALE, 1.0f
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            EgyptianOnnxContract.validateInputs(
                longArrayOf(1, 12), longArrayOf(0, 0),
                EgyptianOnnxContract.Voice.MALE, 1.0f
            )
        }
    }

    @Test fun rejectsOutOfRangeTokensStressAndInvalidSpeed() {
        assertThrows(IllegalArgumentException::class.java) {
            EgyptianOnnxContract.validateInputs(
                longArrayOf(1, 84, 2), longArrayOf(0, 0, 0),
                EgyptianOnnxContract.Voice.MALE, 1.0f
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            EgyptianOnnxContract.validateInputs(
                longArrayOf(1, 12, 2), longArrayOf(0, 3, 0),
                EgyptianOnnxContract.Voice.MALE, 1.0f
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            EgyptianOnnxContract.validateInputs(
                longArrayOf(1, 12, 2), longArrayOf(0, 0, 0),
                EgyptianOnnxContract.Voice.MALE, Float.NaN
            )
        }
    }

    @Test fun rejectsPaddingOrNestedBoundaryTokensInsideAnUtterance() {
        for (invalidId in listOf(0L, 1L, 2L)) {
            assertThrows(IllegalArgumentException::class.java) {
                EgyptianOnnxContract.validateInputs(
                    longArrayOf(1, 12, invalidId, 2), longArrayOf(0, 0, 0, 0),
                    EgyptianOnnxContract.Voice.MALE, 1.0f
                )
            }
        }
    }
}
