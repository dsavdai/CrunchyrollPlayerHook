package io.github.dsavdai.crunchyrollplayerhook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OnlineTranslatorTest {

    @Test
    fun parsesMultiSegmentGoogleGtxResponse() {
        val sample =
            """[[["精灵法师芙莉莲踏上了旅程。","The elven mage Frieren embarks on a journey. ",null,null,3],["她希望理解人类。","She hopes to understand humanity.",null,null,3]],null,"en"]"""
        assertEquals(
            "精灵法师芙莉莲踏上了旅程。她希望理解人类。",
            OnlineTranslator.parseGoogleGtxResponse(sample)
        )
    }

    @Test
    fun parsesEscapedQuotesNewlinesAndUnicodeInGtxResponse() {
        val sample = """[[["第一行\n\"引用\" \u4E2D\u6587","Line 1\n\"Quote\" CN"]],null,"en"]"""
        assertEquals(
            "第一行\n\"引用\" 中文",
            OnlineTranslator.parseGoogleGtxResponse(sample)
        )
    }

    @Test
    fun parsesGoogleClients5FallbackResponse() {
        assertEquals(
            "旅程的终点",
            OnlineTranslator.parseGoogleClients5Response("""[["旅程的终点","en"]]""")
        )
        assertEquals(
            "旅程的终点",
            OnlineTranslator.parseGoogleClients5Response("""["旅程的终点"]""")
        )
    }

    @Test
    fun rejectsMalformedTranslatorResponsesSafely() {
        assertNull(OnlineTranslator.parseGoogleGtxResponse(""))
        assertNull(OnlineTranslator.parseGoogleGtxResponse("{}"))
        assertNull(OnlineTranslator.parseGoogleClients5Response("<html>error</html>"))
    }
}
