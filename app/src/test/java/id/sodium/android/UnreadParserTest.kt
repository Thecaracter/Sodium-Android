package id.sodium.android

import id.sodium.android.webview.UnreadParser
import org.junit.Assert.assertEquals
import org.junit.Test

class UnreadParserTest {

    @Test
    fun parsesCountFromTitle() {
        assertEquals(3, UnreadParser.parse("(3) WhatsApp"))
    }

    @Test
    fun returnsZeroWhenNoParens() {
        assertEquals(0, UnreadParser.parse("WhatsApp"))
    }

    @Test
    fun returnsZeroForNull() {
        assertEquals(0, UnreadParser.parse(null))
    }

    @Test
    fun returnsZeroForEmpty() {
        assertEquals(0, UnreadParser.parse(""))
    }

    @Test
    fun capsAt999() {
        assertEquals(999, UnreadParser.parse("(1234) Telegram"))
    }

    @Test
    fun returns999Exactly() {
        assertEquals(999, UnreadParser.parse("(999) X"))
    }

    @Test
    fun returnsZeroForZero() {
        assertEquals(0, UnreadParser.parse("(0) Messenger"))
    }

    @Test
    fun ignoresNonNumericParens() {
        assertEquals(0, UnreadParser.parse("(abc) Chat"))
    }

    @Test
    fun ignoresParensBeyond40Chars() {
        assertEquals(0, UnreadParser.parse("A".repeat(41) + "(5) x"))
    }

    @Test
    fun parsesFirstParensOnly() {
        assertEquals(5, UnreadParser.parse("(5) (7) Chat"))
    }

    @Test
    fun ignoresSpacedNumber() {
        assertEquals(0, UnreadParser.parse("( 7 ) Chat"))
    }

    @Test
    fun parsesTwoDigit() {
        assertEquals(42, UnreadParser.parse("(42) Instagram"))
    }
}
