package com.phoneuse.ui.chat

import com.phoneuse.i18n.Lang
import com.phoneuse.model.ModelException
import com.phoneuse.model.ModelListException
import com.phoneuse.model.ModelListFailure
import java.io.IOException
import java.net.SocketTimeoutException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression tests for the catalog failure categories and short UI wording (audit fix 3). */
class ModelListFailureTest {
    private val saved = Lang.korean

    @After fun restoreLanguage() { Lang.korean = saved }

    @Test fun classifiesKnownExceptionsWithoutEchoingAResponseBody() {
        for (failure in ModelListFailure.entries) {
            assertEquals(failure, classifyModelListFailure(ModelListException(failure)))
        }
        assertEquals(ModelListFailure.UNAUTHORIZED, classifyModelListFailure(ModelException(401, "no")))
        assertEquals(ModelListFailure.UNAUTHORIZED, classifyModelListFailure(ModelException(403, "no")))
        assertEquals(ModelListFailure.NOT_FOUND, classifyModelListFailure(ModelException(404, "no")))
        assertEquals(ModelListFailure.HTTP, classifyModelListFailure(ModelException(500, "no")))
        assertEquals(ModelListFailure.TIMEOUT, classifyModelListFailure(SocketTimeoutException("timeout")))
        assertEquals(ModelListFailure.NETWORK, classifyModelListFailure(IOException("boom")))
        assertEquals(ModelListFailure.NOT_FOUND, classifyModelListFailure(IOException("request failed: HTTP 404")))
        assertEquals(ModelListFailure.NETWORK, classifyModelListFailure(IllegalStateException("unexpected")))
    }

    @Test fun everyCategoryHasShortLocalisedWordingAndNeverShowsHtml() {
        for (korean in listOf(false, true)) {
            Lang.korean = korean
            for (failure in ModelListFailure.entries) {
                val text = modelListFailureText(failure)
                assertTrue("$failure empty", text.isNotBlank())
                assertFalse("$failure leaked markup: $text", text.contains("<html", ignoreCase = true) || text.contains("<!DOCTYPE", ignoreCase = true))
                assertTrue("$failure too long: $text", text.length < 200)
            }
            val html = modelListFailureText(ModelListFailure.HTML)
            if (korean) {
                assertTrue(html, html.contains("웹 페이지"))
                assertTrue(html, html.contains("API 주소"))
            } else {
                assertTrue(html, html.contains("web page"))
                assertTrue(html, html.contains("API address"))
            }
        }
    }
}
