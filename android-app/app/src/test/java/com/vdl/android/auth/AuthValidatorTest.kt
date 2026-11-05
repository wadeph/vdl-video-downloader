package com.vdl.android.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AuthValidatorTest {

    @Test
    fun validEmailAccepted() {
        assertNull(AuthValidator.validateEmail("user@example.com"))
        assertNull(AuthValidator.validateEmail("user.name+tag@sub.example.co"))
    }

    @Test
    fun blankEmailIsRequired() {
        assertEquals(AuthFieldError.EMAIL_REQUIRED, AuthValidator.validateEmail("   "))
    }

    @Test
    fun malformedEmailIsRejected() {
        assertEquals(AuthFieldError.EMAIL_INVALID, AuthValidator.validateEmail("user"))
        assertEquals(AuthFieldError.EMAIL_INVALID, AuthValidator.validateEmail("user@example"))
        assertEquals(AuthFieldError.EMAIL_INVALID, AuthValidator.validateEmail("user example.com"))
        assertEquals(AuthFieldError.EMAIL_INVALID, AuthValidator.validateEmail("user@example."))
    }

    @Test
    fun blankPasswordIsRequired() {
        assertEquals(AuthFieldError.PASSWORD_REQUIRED, AuthValidator.validatePassword(""))
    }

    @Test
    fun shortPasswordIsRejected() {
        assertEquals(AuthFieldError.PASSWORD_TOO_SHORT, AuthValidator.validatePassword("Ab1"))
    }

    @Test
    fun passwordNeedsLettersAndDigits() {
        assertEquals(AuthFieldError.PASSWORD_TOO_WEAK, AuthValidator.validatePassword("abcdefgh"))
        assertEquals(AuthFieldError.PASSWORD_TOO_WEAK, AuthValidator.validatePassword("12345678"))
    }

    @Test
    fun strongPasswordAccepted() {
        assertNull(AuthValidator.validatePassword("Passw0rd!"))
    }

    @Test
    fun loginPasswordOnlyNeedsToBePresent() {
        assertNull(AuthValidator.validateLoginPassword("123456"))
        assertEquals(AuthFieldError.PASSWORD_REQUIRED, AuthValidator.validateLoginPassword(""))
    }

    @Test
    fun confirmationMustMatch() {
        assertEquals(AuthFieldError.CONFIRM_REQUIRED, AuthValidator.validateConfirmation("a", ""))
        assertEquals(
            AuthFieldError.PASSWORD_MISMATCH,
            AuthValidator.validateConfirmation("Passw0rd!", "Passw0rd"),
        )
        assertNull(AuthValidator.validateConfirmation("Passw0rd!", "Passw0rd!"))
    }
}
