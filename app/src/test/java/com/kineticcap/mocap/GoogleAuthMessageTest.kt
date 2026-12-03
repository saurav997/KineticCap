package com.kineticcap.mocap

import com.google.firebase.auth.FirebaseAuthException
import com.kineticcap.mocap.data.sync.readableAuthError
import org.junit.Assert.assertEquals
import org.junit.Test

class GoogleAuthMessageTest {
    @Test
    fun aGmailAddressWithAPasswordAccountGetsAPlainSentence() {
        val error = FirebaseAuthException(
            "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL",
            "The email address is already in use by another account."
        )
        assertEquals(
            "This Gmail address already has an email and password account. Sign in with that password first.",
            readableAuthError(error)
        )
    }
}
