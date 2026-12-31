package org.rivu.app

import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Classify wrapped extractor failures without exposing URLs or response details. */
internal fun friendlyExtractionError(error: Throwable): String {
    val causes = generateSequence(error) { it.cause }.take(10).toList()
    return when {
        causes.any { it is SignInConfirmNotBotException } ->
            "YouTube requires sign-in to play this video from this connection. You can open it in YouTube or your browser."
        causes.any { it is ReCaptchaException } ->
            "YouTube is limiting requests from this connection. Please try again later."
        causes.any { it is SocketTimeoutException } -> "The connection timed out. Please try again."
        causes.any { it is UnknownHostException || it is ConnectException } ->
            "Couldn’t connect to YouTube. Check your connection, or open Downloads in your library."
        causes.any { it is IOException } -> "Couldn’t reach YouTube. Check your connection and try again."
        else -> "YouTube couldn’t provide this content. It may be restricted, unavailable, or need an extractor update. Please try again."
    }
}
