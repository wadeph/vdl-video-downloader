package com.vdl.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HandleValidatorTest {

    @Test
    fun normalizesCaseAtSignAndWhitespace() {
        assertEquals("ada_01", HandleValidator.normalize("  @Ada_01 "))
        assertEquals("ada", HandleValidator.normalize("ada"))
    }

    @Test
    fun acceptsValidHandles() {
        assertNull(HandleValidator.validate("ada"))
        assertNull(HandleValidator.validate("ada_01"))
        assertNull(HandleValidator.validate("a".repeat(20)))
        assertNull(HandleValidator.validate("@Ada_01"))
    }

    @Test
    fun rejectsEmptyShortAndLongHandles() {
        assertEquals(HandleError.EMPTY, HandleValidator.validate("   "))
        assertEquals(HandleError.LENGTH, HandleValidator.validate("ab"))
        assertEquals(HandleError.LENGTH, HandleValidator.validate("a".repeat(21)))
    }

    @Test
    fun rejectsUnsupportedCharacters() {
        assertEquals(HandleError.CHARSET, HandleValidator.validate("ada lovelace"))
        assertEquals(HandleError.CHARSET, HandleValidator.validate("ada-lovelace"))
        assertEquals(HandleError.CHARSET, HandleValidator.validate("爱达了"))
        assertEquals(HandleError.CHARSET, HandleValidator.validate("ada!"))
    }

    @Test
    fun rejectsReservedNamesIgnoringCase() {
        assertEquals(HandleError.RESERVED, HandleValidator.validate("admin"))
        assertEquals(HandleError.RESERVED, HandleValidator.validate("ADMIN"))
        assertEquals(HandleError.RESERVED, HandleValidator.validate("vdl"))
    }
}
