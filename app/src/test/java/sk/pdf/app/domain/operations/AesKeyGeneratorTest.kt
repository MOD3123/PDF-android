package sk.pdf.app.domain.operations

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AesKeyGeneratorTest {

    @Test
    fun alphabetHasExactly32DistinctSymbols() {
        assertEquals(32, AesKeyGenerator.ALPHABET.length)
        assertEquals(32, AesKeyGenerator.ALPHABET.toSet().size)
    }

    @Test
    fun keyLengthCoversTheAesKeySize() {
        assertEquals(26, AesKeyGenerator.generate(AesStrength.AES_128).length)
        assertEquals(52, AesKeyGenerator.generate(AesStrength.AES_256).length)
        AesStrength.entries.forEach {
            assertTrue(AesKeyGenerator.length(it) * 5 >= it.keyBits)
        }
    }

    @Test
    fun keyUsesOnlyTheAlphabet() {
        val key = AesKeyGenerator.generate(AesStrength.AES_256)
        assertTrue(key.all { it in AesKeyGenerator.ALPHABET })
    }

    @Test
    fun keysDiffer() {
        assertNotEquals(
            AesKeyGenerator.generate(AesStrength.AES_256),
            AesKeyGenerator.generate(AesStrength.AES_256)
        )
    }
}
