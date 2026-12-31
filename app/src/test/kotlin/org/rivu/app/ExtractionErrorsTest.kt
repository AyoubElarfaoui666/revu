package org.rivu.app

import org.junit.Assert.*
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ExtractionErrorsTest {
    @Test fun wrappedNetworkFailuresGetHelpfulMessagesWithoutRawDetails() {
        val dns = friendlyExtractionError(IOException("private detail", UnknownHostException("private.example")))
        assertTrue(dns.contains("Check your connection"))
        assertFalse(dns.contains("private.example"))
        assertTrue(friendlyExtractionError(IOException("wrapper", SocketTimeoutException())).contains("timed out"))
    }

    @Test fun signInAndRateLimitRemainDistinctWhenWrapped() {
        val signIn = friendlyExtractionError(IOException("wrapper", SignInConfirmNotBotException("private detail")))
        val limited = friendlyExtractionError(IOException("wrapper", ReCaptchaException("private detail", "https://example.test")))
        assertTrue(signIn.contains("requires sign-in"))
        assertTrue(limited.contains("limiting requests"))
        assertFalse(signIn.contains("private detail"))
        assertFalse(limited.contains("example.test"))
    }
}
