package io.github.dsavdai.crunchyrollplayerhook

import java.util.Locale

/**
 * High-speed offline Simplified Chinese localization engine for Crunchyroll Android UI,
 * including Show Detail & WatchScreen labels, comma-separated audio/subtitle language lists,
 * content advisory tags, season/episode patterns, and eligibility checks for async synopsis translation.
 */
object ZhLocalizationDict {

    private const val MAX_OFFLINE_TEXT_LENGTH = 260
    private const val MAX_ONLINE_TEXT_LENGTH = 2000

    /**
     * Language tokens (both English and native locale names shown on Crunchyroll Show Details).
     */
    private val LANGUAGE_TOKEN_MAP: Map<String, String> = mapOf(
        "japanese" to "日语",
        "日本語" to "日语",
        "english" to "英语",
        "english (us)" to "英语（美国）",
        "english (uk)" to "英语（英国）",
        "english (india)" to "英语（印度）",
        "chinese" to "中文",
        "chinese (simplified)" to "简体中文",
        "simplified chinese" to "简体中文",
        "chinese (traditional)" to "繁体中文",
        "traditional chinese" to "繁体中文",
        "chinese (mandarin)" to "中文（普通话）",
        "chinese (cantonese)" to "中文（粤语）",
        "mandarin" to "普通话",
        "cantonese" to "粤语",
        "korean" to "韩语",
        "한국어" to "韩语",
        "spanish" to "西班牙语",
        "spanish (latin america)" to "西班牙语（拉美）",
        "spanish (spain)" to "西班牙语（西班牙）",
        "castilian spanish" to "西班牙语（卡斯蒂利亚）",
        "español" to "西班牙语",
        "español (américa latina)" to "西班牙语（拉美）",
        "español (españa)" to "西班牙语（西班牙）",
        "portuguese" to "葡萄牙语",
        "portuguese (brazil)" to "葡萄牙语（巴西）",
        "portuguese (portugal)" to "葡萄牙语（葡萄牙）",
        "português" to "葡萄牙语",
        "português (brasil)" to "葡萄牙语（巴西）",
        "português (portugal)" to "葡萄牙语（葡萄牙）",
        "french" to "法语",
        "français" to "法语",
        "german" to "德语",
        "deutsch" to "德语",
        "italian" to "意大利语",
        "italiano" to "意大利语",
        "russian" to "俄语",
        "русский" to "俄语",
        "arabic" to "阿拉伯语",
        "العربية" to "阿拉伯语",
        "hindi" to "印地语",
        "हिन्दी" to "印地语",
        "indonesian" to "印尼语",
        "bahasa indonesia" to "印尼语",
        "thai" to "泰语",
        "ไทย" to "泰语",
        "vietnamese" to "越南语",
        "tiếng việt" to "越南语",
        "malay" to "马来语",
        "bahasa melayu" to "马来语",
        "tamil" to "泰米尔语",
        "telugu" to "泰卢固语",
        "polish" to "波兰语",
        "turkish" to "土耳其语",
        "original" to "原声",
    )

    /**
     * Content Advisory tags shown on Show Detail & WatchScreen cards.
     */
    private val ADVISORY_TOKEN_MAP: Map<String, String> = mapOf(
        "violence" to "暴力",
        "mild violence" to "轻度暴力",
        "fantasy violence" to "奇幻暴力",
        "graphic violence" to "血腥暴力",
        "blood" to "血腥",
        "blood and gore" to "血腥画面",
        "gore" to "血腥画面",
        "strong language" to "粗俗语言",
        "mild language" to "轻度不当语言",
        "language" to "语言提示",
        "profanity" to "粗口",
        "suggestive content" to "暗示性内容",
        "suggestive themes" to "暗示性主题",
        "sexual content" to "性相关内容",
        "sexual themes" to "性主题",
        "nudity" to "裸露",
        "partial nudity" to "部分裸露",
        "mature themes" to "成人主题",
        "alcohol" to "饮酒",
        "alcohol reference" to "涉及饮酒",
        "alcohol use" to "饮酒画面",
        "tobacco" to "烟草",
        "smoking" to "吸烟画面",
        "drug use" to "药物/毒品",
        "fear" to "恐怖元素",
        "horror" to "惊悚",
        "flashing lights" to "闪烁画面",
        "suicide" to "自杀相关",
        "self-harm" to "自残相关",
        "gambling" to "赌博",
        "crude humor" to "低俗幽默",
        "intense scenes" to "紧张刺激画面",
    )

    /**
     * Normalized lowercase key -> Simplified Chinese UI translation.
     */
    private val EXACT_MAP: Map<String, String> = buildMap {
        putAll(LANGUAGE_TOKEN_MAP)
        putAll(ADVISORY_TOKEN_MAP)

        // ── Bottom navigation & primary sections ──
        put("home", "首页")
        put("my lists", "我的列表")
        put("my list", "我的列表")
        put("watchlist", "追番列表")
        put("crunchylists", "片单")
        put("crunchylist", "片单")
        put("history", "观看历史")
        put("offline", "离线缓存")
        put("offline viewing", "离线观看")
        put("downloads", "离线下载")
        put("browse", "发现")
        put("catalog", "番剧库")
        put("simulcasts", "新番")
        put("simulcast", "同步更新")
        put("simulcast calendar", "新番时间表")
        put("release calendar", "更新日历")
        put("account", "我的")
        put("profile", "个人资料")
        put("profiles", "用户档案")
        put("search", "搜索")
        put("news", "资讯")
        put("games", "游戏")
        put("game vault", "游戏库")
        put("music", "音乐")
        put("featured music", "精选音乐")
        put("store", "商店")
        put("manga", "漫画")

        // ── Video player controls & playback settings ──
        put("playback speed", "播放倍速")
        put("speed", "倍速")
        put("normal", "正常")
        put("audio", "音轨")
        put("audio language", "配音语言")
        put("audio track", "音轨")
        put("audio tracks", "音轨")
        put("audio description", "音频描述")
        put("subtitles", "字幕")
        put("subtitle", "字幕")
        put("subtitles/cc", "字幕 / 隐藏式字幕")
        put("subtitles / cc", "字幕 / 隐藏式字幕")
        put("subtitles & cc", "字幕 / 隐藏式字幕")
        put("subtitles / closed captions", "字幕 / 隐藏式字幕")
        put("subtitle/cc", "字幕 / 隐藏式字幕")
        put("subtitle / cc", "字幕 / 隐藏式字幕")
        put("closed captions", "隐藏式字幕")
        put("closed captions (cc)", "隐藏式字幕 (CC)")
        put("show closed captions", "显示隐藏式字幕")
        put("caption settings", "字幕设置")
        put("subtitle settings", "字幕设置")
        put("video quality", "画质")
        put("quality", "画质")
        put("auto", "自动")
        put("autoplay", "自动连播")
        put("auto-play", "自动连播")
        put("autoplay next episode", "自动播放下一集")
        put("skip intro", "跳过片头")
        put("skip opening", "跳过片头")
        put("skip credits", "跳过片尾")
        put("skip ending", "跳过片尾")
        put("skip outro", "跳过片尾")
        put("skip recap", "跳过前情提要")
        put("skip preview", "跳过预告")
        put("skip ad", "跳过广告")
        put("up next", "即将播放")
        put("next episode", "下一集")
        put("previous episode", "上一集")
        put("play next", "播放下一集")
        put("watch credits", "继续观看片尾")
        put("keep watching", "继续观看")
        put("lock", "锁屏")
        put("lock screen", "锁定屏幕")
        put("screen locked", "屏幕已锁定")
        put("unlock", "解锁")
        put("tap to unlock", "点击解锁")
        put("settings", "设置")
        put("player settings", "播放设置")
        put("playback", "播放")
        put("playback settings", "播放设置")
        put("cast", "投屏")
        put("cast to device", "投屏到设备")
        put("picture-in-picture", "画中画")
        put("report a problem", "反馈问题")
        put("report issue", "反馈问题")
        put("report", "举报")
        put("none", "无")
        put("off", "关闭")
        put("on", "开启")
        put("play", "播放")
        put("pause", "暂停")
        put("replay", "重播")
        put("fullscreen", "全屏")
        put("exit fullscreen", "退出全屏")

        // ── Home feed & discovery carousels ──
        put("continue watching", "继续观看")
        put("top picks for you", "为你精选")
        put("recommended for you", "猜你喜欢")
        put("for you", "为你推荐")
        put("most popular", "最受欢迎")
        put("popular", "热门")
        put("popular near you", "附近热门")
        put("popular anime", "热门番剧")
        put("trending", "正在热播")
        put("trending now", "正在热播")
        put("trending anime", "热门新番")
        put("new episodes", "最新剧集")
        put("just updated", "刚刚更新")
        put("recently updated", "最近更新")
        put("newly added", "最新上线")
        put("new releases", "新番上架")
        put("new", "最新")
        put("simulcast season", "本季新番")
        put("free to watch", "免费观看")
        put("free anime", "免费番剧")
        put("free", "免费")
        put("series", "剧集")
        put("movies", "剧场版")
        put("movie", "剧场版")
        put("anime", "动画")
        put("music videos", "音乐视频")
        put("concerts", "演唱会")
        put("featured", "精选推荐")
        put("staff picks", "编辑精选")
        put("award winners", "获奖作品")
        put("anime awards", "动画大赏")
        put("watch now", "立即观看")
        put("start watching", "开始观看")
        put("resume", "继续播放")
        put("resume watching", "继续观看")
        put("watch again", "重新观看")
        put("view all", "查看全部")
        put("see all", "查看全部")
        put("show more", "展开更多")
        put("show less", "收起")
        put("read more", "展开全部")
        put("read less", "收起")
        put("view more", "查看更多")
        put("view less", "收起")
        put("more", "展开")
        put("less", "收起")
        put("more like this", "相似推荐")
        put("similar", "相似推荐")
        put("related", "相关作品")
        put("explore", "探索")
        put("discover", "发现")
        put("today", "今天")
        put("yesterday", "昨天")
        put("this week", "本周")
        put("last week", "上周")
        put("older", "更早")
        put("coming soon", "即将上线")
        put("premium", "会员专享")

        // ── Show detail, WatchScreen, episodes, badges & actions ──
        put("episodes", "剧集")
        put("all episodes", "全部剧集")
        put("all episodes >", "全部剧集 >")
        put("episode", "集")
        put("seasons", "全部季")
        put("all seasons", "全部季")
        put("season", "季")
        put("next season", "下一季")
        put("previous season", "上一季")
        put("details", "详情")
        put("show details", "番剧详情")
        put("series details", "番剧详情")
        put("more details", "更多详情")
        put("less details", "收起详情")
        put("anime details", "番剧详情")
        put("episode details", "剧集详情")
        put("about", "关于")
        put("overview", "简介")
        put("synopsis", "简介")
        put("description", "简介")
        put("more info", "更多信息")
        put("trailers", "预告片")
        put("watch trailer", "观看预告")
        put("play trailer", "播放预告")
        put("trailers & extras", "预告与花絮")
        put("extras", "花絮")
        put("specials", "特别篇")
        put("bonus", "特典")
        put("comments", "评论")
        put("top comments", "热门评论")
        put("newest comments", "最新评论")
        put("no comments yet", "暂无评论")
        put("be the first to comment", "成为第一个评论的人")
        put("add a comment...", "发表评论...")
        put("write a comment...", "发表评论...")
        put("spoiler", "剧透")
        put("show spoiler", "显示剧透")
        put("hide spoiler", "隐藏剧透")
        put("sub | dub", "字幕 | 配音")
        put("dub | sub", "配音 | 字幕")
        put("sub | dubbed", "字幕 | 配音")
        put("dubbed | sub", "配音 | 字幕")
        put("subtitled", "字幕")
        put("subbed", "字幕")
        put("dubbed", "配音")
        put("sub", "字幕")
        put("dub", "配音")
        put("sub & dub", "字幕与配音")
        put("sub and dub", "字幕与配音")
        put("add to watchlist", "加入追番")
        put("in watchlist", "已在追番")
        put("added to watchlist", "已加入追番")
        put("remove from watchlist", "移出追番")
        put("removed from watchlist", "已移出追番")
        put("add to crunchylist", "添加到片单")
        put("add to list", "添加到列表")
        put("create new list", "新建片单")
        put("create crunchylist", "新建片单")
        put("delete list", "删除片单")
        put("rename list", "重命名片单")
        put("mark as watched", "标记为已看")
        put("mark as unwatched", "标记为未看")
        put("watched", "已观看")
        put("unwatched", "未观看")
        put("download", "下载")
        put("download episode", "下载本集")
        put("download season", "下载本季")
        put("download all", "全部下载")
        put("downloading", "下载中")
        put("queued", "等待下载")
        put("paused", "已暂停")
        put("downloaded", "已下载")
        put("pause download", "暂停下载")
        put("resume download", "继续下载")
        put("cancel download", "取消下载")
        put("delete download", "删除缓存")
        put("remove download", "删除缓存")
        put("delete all downloads", "清空全部缓存")
        put("share", "分享")
        put("share series", "分享番剧")
        put("share episode", "分享本集")
        put("rate", "评分")
        put("rate this series", "为本番评分")
        put("rate this show", "为本番评分")
        put("rating", "评分")
        put("ratings", "评分")
        put("average rating", "平均评分")
        put("reviews", "评价")
        put("like", "赞")
        put("dislike", "踩")
        put("publisher", "发行方")
        put("content advisory", "内容分级提示")
        put("audio & subtitles", "音轨与字幕")
        put("available languages", "可用语言")

        // ── Browse, filters, sort & anime genres ──
        put("all", "全部")
        put("all anime", "全部番剧")
        put("browse all", "浏览全部")
        put("genres", "分类")
        put("genre", "分类")
        put("categories", "分类")
        put("filter", "筛选")
        put("filters", "筛选")
        put("update filters", "应用筛选")
        put("apply filters", "应用筛选")
        put("clear filters", "清除筛选")
        put("reset filters", "重置筛选")
        put("sort", "排序")
        put("sort by", "排序方式")
        put("alphabetical", "按字母排序")
        put("newest", "最新优先")
        put("newest first", "最新优先")
        put("oldest", "最早优先")
        put("oldest first", "最早优先")
        put("popularity", "按热度")
        put("media", "类型")
        put("media type", "内容类型")
        put("action", "动作")
        put("adventure", "冒险")
        put("comedy", "喜剧")
        put("drama", "剧情")
        put("fantasy", "奇幻")
        put("historical", "历史")
        put("isekai", "异世界")
        put("josei", "女性向")
        put("martial arts", "格斗")
        put("mecha", "机甲")
        put("mystery", "悬疑")
        put("romance", "恋爱")
        put("sci-fi", "科幻")
        put("seinen", "青年向")
        put("shojo", "少女")
        put("shonen", "少年")
        put("slice of life", "日常")
        put("sports", "运动")
        put("supernatural", "超自然")
        put("thriller", "惊悚")
        put("psychological", "心理")
        put("harem", "后宫")
        put("ecchi", "福利")
        put("idols", "偶像")
        put("post-apocalyptic", "末世")
        put("gourmet", "美食")
        put("fantasy & sci-fi", "奇幻与科幻")
        put("romance & drama", "恋爱与剧情")

        // ── Account, profiles, preferences & app settings ──
        put("app experience", "应用体验")
        put("preferences", "偏好设置")
        put("general", "通用")
        put("membership", "会员")
        put("membership plan", "会员方案")
        put("subscription", "订阅管理")
        put("go premium", "升级会员")
        put("try free", "免费试用")
        put("free trial", "免费试用")
        put("start free trial", "开始免费试用")
        put("upgrade", "升级")
        put("switch profile", "切换档案")
        put("switch profiles", "切换档案")
        put("manage profiles", "管理档案")
        put("edit profile", "编辑档案")
        put("add profile", "添加档案")
        put("add new", "新建")
        put("delete profile", "删除档案")
        put("who's watching?", "谁在观看？")
        put("profile name", "档案名称")
        put("username", "用户名")
        put("avatar", "头像")
        put("background", "背景")
        put("teen profile", "青少年档案")
        put("profile pin", "档案 PIN 码")
        put("app language", "应用语言")
        put("subtitle/cc language", "字幕语言")
        put("subtitle / cc language", "字幕语言")
        put("subtitle language", "字幕语言")
        put("closed captions settings", "隐藏式字幕设置")
        put("stream using cellular", "使用移动网络播放")
        put("stream using cellular data", "使用移动网络播放")
        put("download using cellular", "使用移动网络下载")
        put("download using cellular data", "使用移动网络下载")
        put("sync using cellular", "使用移动网络缓存")
        put("sync quality", "缓存画质")
        put("download quality", "下载画质")
        put("high", "高")
        put("medium", "中")
        put("low", "低")
        put("standard", "标准")
        put("storage", "存储空间")
        put("storage usage", "已用空间")
        put("available space", "可用空间")
        put("content restrictions", "内容分级限制")
        put("mature content", "限制级内容")
        put("show mature content", "显示限制级内容")
        put("all audiences", "全年龄")
        put("ages 12 and up", "12 岁及以上")
        put("ages 14 and up", "14 岁及以上")
        put("ages 16 and up", "16 岁及以上")
        put("ages 18 and up", "18 岁及以上")
        put("notifications", "通知设置")
        put("push notifications", "推送通知")
        put("email notifications", "邮件通知")
        put("history & privacy", "历史与隐私")
        put("privacy", "隐私设置")
        put("clear watch history", "清除观看历史")
        put("clear search history", "清除搜索历史")
        put("clear history", "清除历史记录")
        put("change email", "修改邮箱")
        put("change password", "修改密码")
        put("email", "邮箱")
        put("password", "密码")
        put("connected devices", "已关联设备")
        put("activate device", "激活设备")
        put("link device", "关联设备")
        put("need help?", "需要帮助？")
        put("help", "帮助")
        put("help center", "帮助中心")
        put("support", "客户支持")
        put("terms of use", "使用条款")
        put("terms", "条款")
        put("privacy policy", "隐私政策")
        put("cookie policy", "Cookie 政策")
        put("open source licenses", "开源许可")
        put("do not sell my personal information", "不要出售我的个人信息")
        put("your privacy choices", "隐私选项")
        put("app version", "应用版本")
        put("version", "版本")
        put("log in", "登录")
        put("sign in", "登录")
        put("create account", "注册账号")
        put("log out", "退出登录")
        put("sign out", "退出登录")
        put("delete account", "注销账号")

        // ── Common buttons, dialogs, search & states ──
        put("ok", "确定")
        put("save", "保存")
        put("cancel", "取消")
        put("confirm", "确认")
        put("continue", "继续")
        put("back", "返回")
        put("next", "下一步")
        put("done", "完成")
        put("close", "关闭")
        put("apply", "应用")
        put("reset", "重置")
        put("clear", "清除")
        put("clear all", "全部清除")
        put("delete", "删除")
        put("remove", "移除")
        put("edit", "编辑")
        put("create", "创建")
        put("update", "更新")
        put("retry", "重试")
        put("try again", "重试")
        put("refresh", "刷新")
        put("yes", "是")
        put("no", "否")
        put("discard", "放弃")
        put("keep", "保留")
        put("learn more", "了解更多")
        put("got it", "知道了")
        put("skip", "跳过")
        put("search...", "搜索...")
        put("search anime", "搜索番剧")
        put("search crunchyroll", "搜索 Crunchyroll")
        put("recent searches", "最近搜索")
        put("top results", "最佳匹配")
        put("no results found", "未找到相关结果")
        put("no internet connection", "无网络连接")
        put("you're offline", "当前处于离线状态")
        put("something went wrong", "出错了，请稍后重试")
        put("loading...", "加载中...")
        put("please wait", "请稍候")
        put("your watchlist is empty", "你的追番列表为空")
        put("no downloads yet", "暂无离线缓存")
        put("no history yet", "暂无观看记录")
    }

    private val NON_TRANSLATABLE_TOKENS = setOf(
        "crunchyroll", "widevine", "android", "hdr", "hd", "4k", "cc",
        "1080p", "720p", "480p", "360p", "240p", "auto", "ok", "tv", "ova", "ona",
    )

    // Dynamic UI patterns
    private val SEASON_ONLY_REGEX = Regex("(?i)^season\\s+(\\d+)$")
    private val SEASON_PART_REGEX = Regex("(?i)^season\\s+(\\d+)\\s+part\\s+(\\d+)$")
    private val SEASON_WITH_TITLE_REGEX = Regex("(?i)^(?:season\\s+|s)(\\d+)\\s*[:\\-–]\\s*(.+)$")
    private val EPISODE_ONLY_REGEX = Regex("(?i)^episode\\s+(\\d+)$")
    private val SE_PAIR_REGEX = Regex("(?i)^s(\\d+)\\s*[:·•\\-]?\\s*e(\\d+)$")
    private val WATCH_SE_REGEX = Regex("(?i)^(continue watching|continue|resume watching|resume|start watching|watch|play)\\s*:?\\s*s(\\d+)\\s*e(\\d+)$")
    private val WATCH_E_ONLY_REGEX = Regex("(?i)^(continue watching|continue|resume watching|resume|start watching|watch|play|up next)\\s*:?\\s*e(\\d+)$")
    private val COUNT_EPISODES_REGEX = Regex("(?i)^(\\d+)\\s+episodes?$")
    private val COUNT_SEASONS_REGEX = Regex("(?i)^(\\d+)\\s+seasons?$")
    private val COUNT_VIDEOS_REGEX = Regex("(?i)^(\\d+)\\s+videos?$")
    private val COUNT_COMMENTS_REGEX = Regex("(?i)^([\\d.,]+[KkMm]?)\\s+comments?$")
    private val COUNT_RATINGS_REGEX = Regex("(?i)^([\\d.,]+[KkMm]?)\\s+ratings?$")
    private val AVG_RATING_REGEX = Regex("(?i)^average rating\\s*:?\\s*(.+)$")
    private val TIME_LEFT_HM_REGEX = Regex("(?i)^(\\d+)h\\s+(\\d+)m\\s+left$")
    private val TIME_LEFT_M_REGEX = Regex("(?i)^(\\d+)m\\s+left$")
    private val TIME_LEFT_S_REGEX = Regex("(?i)^(\\d+)s\\s+left$")
    private val RUNTIME_HM_REGEX = Regex("^(\\d+)h\\s+(\\d+)m$")
    private val RUNTIME_M_REGEX = Regex("^(\\d+)m$")
    private val UP_NEXT_IN_REGEX = Regex("(?i)^(?:up next|next episode)\\s+in\\s+(\\d+)s?$")
    private val VERSION_REGEX = Regex("(?i)^(?:app\\s+)?version\\s+([\\d.a-zA-Z\\-+]+)$")
    private val SIMULCAST_SEASON_REGEX = Regex("(?i)^(winter|spring|summer|fall|autumn)\\s+(20\\d{2})$")
    private val BECAUSE_WATCHED_REGEX = Regex("(?i)^because you watched\\s+(.+)$")
    private val TRENDING_IN_REGEX = Regex("(?i)^trending(?:\\s+anime)?\\s+in\\s+(.+)$")
    private val LABELED_META_REGEX = Regex("(?i)^(audio|subtitles|subtitles/cc|content advisory|publisher)\\s*:\\s*(.+)$")
    private val BADGE_COMPOUND_REGEX = Regex("(?i)^(.+?\\s*[·•|]\\s*)(sub\\s*\\|\\s*dub|dub\\s*\\|\\s*sub|subtitled|dubbed|subbed)(\\s*[·•|].*)?$")
    private val SPEED_VALUE_REGEX = Regex("^\\d+(?:\\.\\d+)?x$", RegexOption.IGNORE_CASE)
    private val TIMESTAMP_REGEX = Regex("^\\d{1,2}:\\d{2}(?::\\d{2})?(?:\\s*/\\s*\\d{1,2}:\\d{2}(?::\\d{2})?)?$")

    /**
     * Translates an English Crunchyroll UI string synchronously using the offline dictionary
     * and dynamic rules. Returns null if no offline translation applies.
     */
    fun translate(source: CharSequence?): String? {
        if (source == null) return null
        val len = source.length
        if (len == 0 || len > MAX_OFFLINE_TEXT_LENGTH) return null

        val raw = source.toString()
        if (shouldSkipCommon(raw)) return null

        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        val translatedCore = translateTrimmed(trimmed) ?: return null
        return preserveOuterWhitespace(raw, trimmed, translatedCore)
    }

    /**
     * Determines whether an unmatched text string (such as a Show Detail synopsis, episode
     * description, or episode title on ShowPageActivity / WatchScreenActivity) should be sent
     * to the async online translator.
     */
    fun isEligibleForOnlineTranslation(source: CharSequence?, isDetailScreen: Boolean): Boolean {
        if (source == null) return false
        val len = source.length
        if (len < 6 || len > MAX_ONLINE_TEXT_LENGTH) return false

        val raw = source.toString()
        if (shouldSkipCommon(raw)) return false

        val trimmed = raw.trim()
        if (trimmed.length < 6) return false
        if (SPEED_VALUE_REGEX.matches(trimmed) || TIMESTAMP_REGEX.matches(trimmed)) return false
        if (trimmed.startsWith("@") || trimmed.startsWith("#")) return false
        if (NON_TRANSLATABLE_TOKENS.contains(trimmed.lowercase(Locale.ROOT))) return false

        var asciiLetters = 0
        var wordCount = 0
        var inWord = false
        for (i in trimmed.indices) {
            val ch = trimmed[i]
            if (ch in 'A'..'Z' || ch in 'a'..'z') {
                asciiLetters++
                if (!inWord) {
                    wordCount++
                    inWord = true
                }
            } else if (ch == '\'' || ch == '-') {
                // Keep contractions / hyphenated words together.
            } else {
                inWord = false
            }
        }
        if (asciiLetters < 5) return false

        // Detail screens (ShowPage / WatchScreen): translate synopses, episode descriptions,
        // episode titles (e.g., "E1 - The Journey's End"), and unmatched multi-word labels.
        if (isDetailScreen) {
            return wordCount >= 2 && trimmed.length >= 8
        }

        // Other screens: only auto-translate real English prose / descriptions (4+ words, >= 24 chars)
        // so navigation chrome, usernames, or short titles are not unexpectedly altered.
        return wordCount >= 4 && trimmed.length >= 24
    }

    fun preserveOuterWhitespace(raw: String, trimmed: String, translatedCore: String): String {
        if (trimmed.length == raw.length) return translatedCore
        val leadingEnd = raw.indexOf(trimmed)
        if (leadingEnd < 0) return translatedCore
        val trailingStart = leadingEnd + trimmed.length
        return raw.substring(0, leadingEnd) + translatedCore + raw.substring(trailingStart)
    }

    private fun shouldSkipCommon(text: String): Boolean {
        var hasLetter = false
        for (i in text.indices) {
            val ch = text[i]
            if (ch in '\u4E00'..'\u9FFF') return true
            if (ch == '%') return true
            if (Character.isLetter(ch)) hasLetter = true
        }
        if (!hasLetter) return true
        if (text.contains("://") || text.contains('_') || text.contains('@')) return true
        val first = text[0]
        if (first == '/' || first == '{' || first == '[') return true
        return false
    }

    private fun translateTrimmed(text: String): String? {
        // Support short stacked UI buttons/labels containing newlines (e.g., "Start Watching\nS1 E1").
        if (text.contains('\n')) {
            val lines = text.split('\n')
            if (lines.size in 2..4 && lines.all { it.length <= 64 }) {
                var changed = false
                val translatedLines = lines.map { line ->
                    val t = line.trim()
                    if (t.isEmpty()) {
                        line
                    } else {
                        val hit = translateSingleLine(t)
                        if (hit != null) {
                            changed = true
                            preserveOuterWhitespace(line, t, hit)
                        } else {
                            line
                        }
                    }
                }
                if (changed) return translatedLines.joinToString("\n")
            }
            return null
        }
        return translateSingleLine(text)
    }

    private fun translateSingleLine(text: String): String? {
        val hasSpace = text.indexOf(' ') >= 0
        val firstChar = text[0]

        // Guard: skip bare all-lowercase single ASCII tokens (e.g., "home", "audio", "account")
        // so internal route names / enum keys are never mutated.
        val isBareLowercaseSingleWord = !hasSpace && firstChar in 'a'..'z' && text.all { it in 'a'..'z' || it == '-' }
        if (!isBareLowercaseSingleWord) {
            val key = text.lowercase(Locale.ROOT)
            EXACT_MAP[key]?.let { return it }
        }

        // Check dynamic patterns first (including "Audio: ...", "Content Advisory: ...")
        // before generic comma-separated lists.
        translateDynamicPattern(text)?.let { return it }

        // Comma-separated language or content advisory lists on Show Detail page.
        if (text.contains(',') && !text.contains(':')) {
            translateCommaSeparatedList(text)?.let { return it }
        }

        return null
    }

    private fun translateCommaSeparatedList(text: String): String? {
        val parts = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 2 || parts.size > 30) return null

        var matched = 0
        val out = ArrayList<String>(parts.size)
        for (part in parts) {
            val lower = part.lowercase(Locale.ROOT)
            val cn = LANGUAGE_TOKEN_MAP[lower] ?: ADVISORY_TOKEN_MAP[lower]
            if (cn != null) {
                matched++
                out.add(cn)
            } else {
                out.add(part)
            }
        }
        // Only treat as a language/advisory list if at least half of the items matched known tags.
        return if (matched >= 2 || (matched >= 1 && matched * 2 >= parts.size)) {
            out.joinToString("、")
        } else {
            null
        }
    }

    private fun translateDynamicPattern(text: String): String? {
        val first = text[0]

        if (first in '0'..'9') {
            COUNT_EPISODES_REGEX.matchEntire(text)?.let { return "${it.groupValues[1]} 集" }
            COUNT_SEASONS_REGEX.matchEntire(text)?.let { return "${it.groupValues[1]} 季" }
            COUNT_VIDEOS_REGEX.matchEntire(text)?.let { return "${it.groupValues[1]} 个视频" }
            COUNT_COMMENTS_REGEX.matchEntire(text)?.let { return "${it.groupValues[1]} 条评论" }
            COUNT_RATINGS_REGEX.matchEntire(text)?.let { return "${it.groupValues[1]} 人评分" }
            TIME_LEFT_HM_REGEX.matchEntire(text)?.let {
                return "剩余 ${it.groupValues[1]} 小时 ${it.groupValues[2]} 分钟"
            }
            TIME_LEFT_M_REGEX.matchEntire(text)?.let { return "剩余 ${it.groupValues[1]} 分钟" }
            TIME_LEFT_S_REGEX.matchEntire(text)?.let { return "剩余 ${it.groupValues[1]} 秒" }
            RUNTIME_HM_REGEX.matchEntire(text)?.let {
                return "${it.groupValues[1]} 小时 ${it.groupValues[2]} 分钟"
            }
            RUNTIME_M_REGEX.matchEntire(text)?.let { return "${it.groupValues[1]} 分钟" }
            BADGE_COMPOUND_REGEX.matchEntire(text)?.let { m ->
                val badgeCn = EXACT_MAP[m.groupValues[2].lowercase(Locale.ROOT)] ?: return@let null
                return m.groupValues[1] + badgeCn + m.groupValues[3]
            }
            return null
        }

        if (first !in 'A'..'Z') return null

        SEASON_ONLY_REGEX.matchEntire(text)?.let { return "第 ${it.groupValues[1]} 季" }
        SEASON_PART_REGEX.matchEntire(text)?.let {
            return "第 ${it.groupValues[1]} 季 第 ${it.groupValues[2]} 部分"
        }
        EPISODE_ONLY_REGEX.matchEntire(text)?.let { return "第 ${it.groupValues[1]} 集" }
        SE_PAIR_REGEX.matchEntire(text)?.let {
            return "第${it.groupValues[1]}季 第${it.groupValues[2]}集"
        }
        WATCH_SE_REGEX.matchEntire(text)?.let { m ->
            val verb = mapWatchVerb(m.groupValues[1])
            return "$verb 第${m.groupValues[2]}季 第${m.groupValues[3]}集"
        }
        WATCH_E_ONLY_REGEX.matchEntire(text)?.let { m ->
            val verb = mapWatchVerb(m.groupValues[1])
            return "$verb 第 ${m.groupValues[2]} 集"
        }
        UP_NEXT_IN_REGEX.matchEntire(text)?.let { return "${it.groupValues[1]} 秒后播放下一集" }
        AVG_RATING_REGEX.matchEntire(text)?.let { return "平均评分：${it.groupValues[1]}" }
        VERSION_REGEX.matchEntire(text)?.let { return "版本 ${it.groupValues[1]}" }
        SIMULCAST_SEASON_REGEX.matchEntire(text)?.let { m ->
            val seasonCn = when (m.groupValues[1].lowercase(Locale.ROOT)) {
                "winter" -> "冬季"
                "spring" -> "春季"
                "summer" -> "夏季"
                else -> "秋季"
            }
            return "${m.groupValues[2]} 年${seasonCn}新番"
        }
        BECAUSE_WATCHED_REGEX.matchEntire(text)?.let { return "因为你看过 ${it.groupValues[1]}" }
        TRENDING_IN_REGEX.matchEntire(text)?.let { return "热门番剧" }

        LABELED_META_REGEX.matchEntire(text)?.let { m ->
            val labelCn = EXACT_MAP[m.groupValues[1].lowercase(Locale.ROOT)] ?: return@let null
            val rawVal = m.groupValues[2].trim()
            val valCn = translateTrimmed(rawVal) ?: rawVal
            return "$labelCn：$valCn"
        }

        SEASON_WITH_TITLE_REGEX.matchEntire(text)?.let { m ->
            val titlePart = m.groupValues[2].trim()
            val titleCn = translateTrimmed(titlePart) ?: titlePart
            return "第 ${m.groupValues[1]} 季：$titleCn"
        }

        BADGE_COMPOUND_REGEX.matchEntire(text)?.let { m ->
            val badgeCn = EXACT_MAP[m.groupValues[2].lowercase(Locale.ROOT)] ?: return@let null
            return m.groupValues[1] + badgeCn + m.groupValues[3]
        }

        return null
    }

    private fun mapWatchVerb(raw: String): String {
        return when (raw.lowercase(Locale.ROOT)) {
            "continue", "continue watching", "resume", "resume watching" -> "继续观看"
            "start watching" -> "开始观看"
            "up next" -> "即将播放"
            "watch" -> "观看"
            else -> "播放"
        }
    }
}
