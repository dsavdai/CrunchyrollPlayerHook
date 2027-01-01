package io.github.dsavdai.crunchyrollplayerhook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZhLocalizationDictTest {

    @Test
    fun translatesNavigationPlayerAndSettingsStrings() {
        assertEquals("首页", ZhLocalizationDict.translate("Home"))
        assertEquals("首页", ZhLocalizationDict.translate("HOME"))
        assertEquals("我的列表", ZhLocalizationDict.translate("My Lists"))
        assertEquals("追番列表", ZhLocalizationDict.translate("Watchlist"))
        assertEquals("发现", ZhLocalizationDict.translate("Browse"))
        assertEquals("新番", ZhLocalizationDict.translate("Simulcasts"))
        assertEquals("我的", ZhLocalizationDict.translate("Account"))

        assertEquals("播放倍速", ZhLocalizationDict.translate("Playback Speed"))
        assertEquals("跳过片头", ZhLocalizationDict.translate("Skip Intro"))
        assertEquals("跳过片头", ZhLocalizationDict.translate("SKIP INTRO"))
        assertEquals("跳过片尾", ZhLocalizationDict.translate("Skip Credits"))
        assertEquals("字幕 / 隐藏式字幕", ZhLocalizationDict.translate("Subtitles/CC"))
        assertEquals("画质", ZhLocalizationDict.translate("Video Quality"))
        assertEquals("自动连播", ZhLocalizationDict.translate("Autoplay"))
        assertEquals("日语", ZhLocalizationDict.translate("Japanese"))
        assertEquals("简体中文", ZhLocalizationDict.translate("Chinese (Simplified)"))
        assertEquals("使用移动网络播放", ZhLocalizationDict.translate("Stream Using Cellular"))
        assertEquals("内容分级限制", ZhLocalizationDict.translate("Content Restrictions"))
        assertEquals("字幕 | 配音", ZhLocalizationDict.translate("Sub | Dub"))
    }

    @Test
    fun translatesShowDetailPageLabelsLanguagesAdvisoriesAndStackedButtons() {
        assertEquals("番剧详情", ZhLocalizationDict.translate("Series Details"))
        assertEquals("更多详情", ZhLocalizationDict.translate("More Details"))
        assertEquals("全部剧集 >", ZhLocalizationDict.translate("All Episodes >"))
        assertEquals("下一季", ZhLocalizationDict.translate("Next Season"))
        assertEquals("上一季", ZhLocalizationDict.translate("Previous Season"))
        assertEquals("精选音乐", ZhLocalizationDict.translate("Featured Music"))
        assertEquals("为本番评分", ZhLocalizationDict.translate("Rate This Series"))
        assertEquals("展开", ZhLocalizationDict.translate("More"))
        assertEquals("收起", ZhLocalizationDict.translate("Less"))

        // Comma-separated audio/subtitle languages & content advisory lists
        assertEquals(
            "日语、英语、法语、德语",
            ZhLocalizationDict.translate("Japanese, English, Français, Deutsch")
        )
        assertEquals(
            "暴力、血腥、粗俗语言",
            ZhLocalizationDict.translate("Violence, Blood, Strong Language")
        )
        assertEquals(
            "音轨：日语、英语",
            ZhLocalizationDict.translate("Audio: Japanese, English")
        )
        assertEquals(
            "内容分级提示：暴力、暗示性内容",
            ZhLocalizationDict.translate("Content Advisory: Violence, Suggestive Content")
        )

        // Stacked CTA buttons with newline
        assertEquals(
            "开始观看\n第1季 第1集",
            ZhLocalizationDict.translate("Start Watching\nS1 E1")
        )
        assertEquals("开始观看 第 1 集", ZhLocalizationDict.translate("Start Watching E1"))
        assertEquals("继续观看 第1季 第5集", ZhLocalizationDict.translate("Continue Watching S1 E5"))
        assertEquals("第 1 季 第 2 部分", ZhLocalizationDict.translate("Season 1 Part 2"))
        assertEquals("第 1 季：Frieren", ZhLocalizationDict.translate("S1: Frieren"))
        assertEquals("平均评分：4.9 (123.4K)", ZhLocalizationDict.translate("Average Rating: 4.9 (123.4K)"))
        assertEquals("16+ · 字幕 | 配音", ZhLocalizationDict.translate("16+ · Sub | Dub"))
    }

    @Test
    fun translatesDynamicEpisodeTimeAndSeasonPatterns() {
        assertEquals("第 2 季", ZhLocalizationDict.translate("Season 2"))
        assertEquals("第 12 集", ZhLocalizationDict.translate("Episode 12"))
        assertEquals("第1季 第12集", ZhLocalizationDict.translate("S1 E12"))
        assertEquals("继续观看 第2季 第5集", ZhLocalizationDict.translate("Continue: S2 E5"))
        assertEquals("24 集", ZhLocalizationDict.translate("24 Episodes"))
        assertEquals("1 季", ZhLocalizationDict.translate("1 Season"))
        assertEquals("123.4K 人评分", ZhLocalizationDict.translate("123.4K Ratings"))
        assertEquals("剩余 15 分钟", ZhLocalizationDict.translate("15m left"))
        assertEquals("剩余 1 小时 12 分钟", ZhLocalizationDict.translate("1h 12m left"))
        assertEquals("24 分钟", ZhLocalizationDict.translate("24m"))
        assertEquals("5 秒后播放下一集", ZhLocalizationDict.translate("Up Next in 5s"))
        assertEquals("版本 3.132.0", ZhLocalizationDict.translate("Version 3.132.0"))
        assertEquals("2026 年冬季新番", ZhLocalizationDict.translate("Winter 2026"))
        assertEquals("因为你看过 Frieren", ZhLocalizationDict.translate("Because You Watched Frieren"))
    }

    @Test
    fun evaluatesOnlineTranslationEligibilityAccurately() {
        val synopsis = "After a ten-year quest to defeat the Demon King alongside her party, the elven mage Frieren embarks on a quiet journey to understand humanity."
        assertNull(ZhLocalizationDict.translate(synopsis))
        assertTrue(ZhLocalizationDict.isEligibleForOnlineTranslation(synopsis, isDetailScreen = true))
        assertTrue(ZhLocalizationDict.isEligibleForOnlineTranslation(synopsis, isDetailScreen = false))

        // Episode title on detail screen -> eligible on detail screen, not randomly translated on home
        val epTitle = "E1 - The Journey's End"
        assertTrue(ZhLocalizationDict.isEligibleForOnlineTranslation(epTitle, isDetailScreen = true))
        assertFalse(ZhLocalizationDict.isEligibleForOnlineTranslation(epTitle, isDetailScreen = false))

        // Technical / non-prose strings must never be sent to online translator
        assertFalse(ZhLocalizationDict.isEligibleForOnlineTranslation("1.75x", isDetailScreen = true))
        assertFalse(ZhLocalizationDict.isEligibleForOnlineTranslation("12:34 / 23:45", isDetailScreen = true))
        assertFalse(ZhLocalizationDict.isEligibleForOnlineTranslation("https://crunchyroll.com/show", isDetailScreen = true))
        assertFalse(ZhLocalizationDict.isEligibleForOnlineTranslation("已经是中文简介内容了", isDetailScreen = true))
    }

    @Test
    fun skipsInternalKeysTemplatesUrlsAndAlreadyChineseText() {
        assertNull(ZhLocalizationDict.translate("home"))
        assertNull(ZhLocalizationDict.translate("account"))
        assertNull(ZhLocalizationDict.translate("audio"))
        assertNull(ZhLocalizationDict.translate("profile"))
        assertNull(ZhLocalizationDict.translate("Season %1\$d"))
        assertNull(ZhLocalizationDict.translate("%d Episodes"))
        assertNull(ZhLocalizationDict.translate("https://www.crunchyroll.com"))
        assertNull(ZhLocalizationDict.translate("playback_speed_enabled"))
        assertNull(ZhLocalizationDict.translate("{\"tab\":\"home\"}"))
        assertNull(ZhLocalizationDict.translate("播放倍速"))
    }

    @Test
    fun preservesSurroundingWhitespace() {
        assertEquals(" 跳过片头 ", ZhLocalizationDict.translate(" Skip Intro "))
    }
}
