package io.github.dsavdai.crunchyrollplayerhook

import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight, zero-config async English -> Simplified Chinese translator for dynamic Crunchyroll
 * content (show synopses, episode descriptions, episode titles, and unmatched detail labels).
 *
 * Uses Google Translate's public free endpoint (with secondary fallback) plus a persistent
 * disk-backed cache under Crunchyroll's own cache directory so previously seen synopses
 * render in 0ms without repeated network calls.
 */
internal object OnlineTranslator {

    private const val CACHE_FILE_NAME = "cr_zh_trans_cache_v1.properties"
    private const val MAX_CACHE_ENTRIES = 1500
    private const val CONNECT_TIMEOUT_MS = 5000
    private const val READ_TIMEOUT_MS = 7000
    private const val FAILURE_BACKOFF_MS = 30_000L
    private const val FLUSH_DEBOUNCE_MS = 2500L

    private val EPISODE_PREFIX_REGEX = Regex("^(?:S(\\d+)\\s*)?E(\\d+)\\s*([\\-–:·•])\\s*(.+)$", RegexOption.IGNORE_CASE)

    private val cache = ConcurrentHashMap<String, String>()
    private val failedUntil = ConcurrentHashMap<String, Long>()
    private val inFlight = ConcurrentHashMap<String, MutableList<(String) -> Unit>>()

    private val executor = Executors.newFixedThreadPool(3) { runnable ->
        Thread(runnable, "cr-zh-translator").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY + 1
        }
    }

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val initialized = AtomicBoolean(false)
    private val flushScheduled = AtomicBoolean(false)

    @Volatile
    private var cacheFile: File? = null

    fun init(appInfo: ApplicationInfo) {
        if (!initialized.compareAndSet(false, true)) return
        val dataDir = appInfo.dataDir ?: return
        val cacheDir = File(dataDir, "cache")
        if (!cacheDir.exists()) {
            runCatching { cacheDir.mkdirs() }
        }
        val file = File(cacheDir, CACHE_FILE_NAME)
        cacheFile = file
        executor.execute { loadDiskCache(file) }
    }

    fun getCached(text: String): String? = cache[text.trim()]

    /**
     * Prefetches a translation into the cache without binding a UI callback.
     */
    fun prefetch(text: String) {
        val key = text.trim()
        if (key.isEmpty() || cache.containsKey(key)) return
        translateAsync(key) {}
    }

    /**
     * Translates [text] asynchronously. Invokes [onTranslated] on the Main thread if successful.
     * Deduplicates concurrent requests for the same source string.
     */
    fun translateAsync(text: String, onTranslated: (String) -> Unit) {
        val key = text.trim()
        if (key.isEmpty()) return

        cache[key]?.let { cached ->
            postOnMain { onTranslated(cached) }
            return
        }

        val now = System.currentTimeMillis()
        val backoff = failedUntil[key]
        if (backoff != null && now < backoff) return

        var shouldStartNetwork = false
        val callbacks = inFlight.compute(key) { _, existing ->
            if (existing != null) {
                existing.add(onTranslated)
                existing
            } else {
                shouldStartNetwork = true
                mutableListOf(onTranslated)
            }
        }
        if (!shouldStartNetwork || callbacks == null) return

        executor.execute {
            val result = runCatching { translateWithPrefixPreservation(key) }
                .onFailure { LogUtil.w("Online translation failed", it) }
                .getOrNull()

            val waiters = inFlight.remove(key) ?: emptyList()
            if (!result.isNullOrBlank() && result != key) {
                putInCache(key, result)
                if (waiters.isNotEmpty()) {
                    postOnMain {
                        for (cb in waiters) {
                            runCatching { cb(result) }
                        }
                    }
                }
            } else {
                failedUntil[key] = System.currentTimeMillis() + FAILURE_BACKOFF_MS
            }
        }
    }

    private fun translateWithPrefixPreservation(text: String): String? {
        // Preserve clean "第1季 第2集 - <translated title>" formatting for episode rows.
        val epMatch = EPISODE_PREFIX_REGEX.matchEntire(text)
        if (epMatch != null) {
            val season = epMatch.groupValues[1]
            val ep = epMatch.groupValues[2]
            val title = epMatch.groupValues[4].trim()
            val translatedTitle = fetchTranslation(title) ?: return null
            val prefix = if (season.isNotEmpty()) "第${season}季 第${ep}集" else "第${ep}集"
            return "$prefix - $translatedTitle"
        }
        return fetchTranslation(text)
    }

    private fun fetchTranslation(text: String): String? {
        // 1. Primary: Google Translate public gtx endpoint.
        queryGoogleGtx(text)?.let { return it }
        // 2. Fallback: Google Chrome dict-ex endpoint.
        queryGoogleClients5(text)?.let { return it }
        return null
    }

    private fun queryGoogleGtx(text: String): String? {
        return runCatching {
            val encoded = URLEncoder.encode(text, "UTF-8")
            val url = URL(
                "https://translate.googleapis.com/translate_a/single" +
                    "?client=gtx&sl=auto&tl=zh-CN&dt=t&q=$encoded"
            )
            val body = httpGet(url) ?: return null
            parseGoogleGtxResponse(body)
        }.getOrNull()
    }

    private fun queryGoogleClients5(text: String): String? {
        return runCatching {
            val encoded = URLEncoder.encode(text, "UTF-8")
            val url = URL(
                "https://clients5.google.com/translate_a/t" +
                    "?client=dict-chrome-ex&sl=auto&tl=zh-CN&q=$encoded"
            )
            val body = httpGet(url) ?: return null
            parseGoogleClients5Response(body)
        }.getOrNull()
    }

    private fun httpGet(url: URL): String? {
        val conn = (url.openConnection() as? HttpURLConnection) ?: return null
        return try {
            conn.requestMethod = "GET"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
            )
            conn.setRequestProperty("Accept", "application/json, text/plain, */*")
            if (conn.responseCode !in 200..299) return null
            BufferedReader(InputStreamReader(conn.inputStream, StandardCharsets.UTF_8)).use { reader ->
                val sb = StringBuilder()
                val buf = CharArray(2048)
                while (true) {
                    val read = reader.read(buf)
                    if (read <= 0) break
                    sb.append(buf, 0, read)
                }
                sb.toString()
            }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Pure-Kotlin parser for Google Translate gtx JSON array:
     * [[["translated seg 1","orig 1",...],["translated seg 2","orig 2",...]],null,"en",...]
     */
    internal fun parseGoogleGtxResponse(json: String): String? {
        val s = json.trim()
        if (!s.startsWith("[[")) return null

        var i = 0
        val n = s.length
        // Skip outer '[' and first array '['
        if (s[i] != '[') return null
        i++
        i = skipWs(s, i)
        if (i >= n || s[i] != '[') return null
        i++

        val out = StringBuilder()
        while (i < n) {
            i = skipWs(s, i)
            if (i >= n) break
            if (s[i] == ']') break
            if (s[i] == ',') {
                i++
                continue
            }
            if (s[i] != '[') break
            // Inside a segment array: ["translated", "original", ...]
            i++
            i = skipWs(s, i)
            if (i < n && s[i] == '"') {
                val parsed = readJsonString(s, i) ?: return null
                out.append(parsed.first)
                i = parsed.second
            }
            // Skip remainder of this segment array until its matching ']'
            i = skipBalancedArrayRemainder(s, i)
        }
        return out.toString().trim().takeIf { it.isNotEmpty() }
    }

    /**
     * Pure-Kotlin parser for Google clients5 response: [["translated","en"]] or ["translated"].
     */
    internal fun parseGoogleClients5Response(json: String): String? {
        val s = json.trim()
        if (!s.startsWith("[")) return null
        var i = 1
        val n = s.length
        i = skipWs(s, i)
        if (i < n && s[i] == '[') {
            i++
            i = skipWs(s, i)
        }
        if (i < n && s[i] == '"') {
            val parsed = readJsonString(s, i) ?: return null
            return parsed.first.trim().takeIf { it.isNotEmpty() }
        }
        return null
    }

    private fun skipWs(s: String, start: Int): Int {
        var i = start
        while (i < s.length && s[i] <= ' ') i++
        return i
    }

    private fun readJsonString(s: String, quoteIndex: Int): Pair<String, Int>? {
        if (quoteIndex >= s.length || s[quoteIndex] != '"') return null
        val sb = StringBuilder()
        var i = quoteIndex + 1
        val n = s.length
        while (i < n) {
            val ch = s[i++]
            when (ch) {
                '"' -> return sb.toString() to i
                '\\' -> {
                    if (i >= n) return null
                    when (val esc = s[i++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (i + 4 > n) return null
                            val code = s.substring(i, i + 4).toIntOrNull(16) ?: return null
                            sb.append(code.toChar())
                            i += 4
                        }
                        else -> sb.append(esc)
                    }
                }
                else -> sb.append(ch)
            }
        }
        return null
    }

    private fun skipBalancedArrayRemainder(s: String, start: Int): Int {
        var i = start
        var depth = 1
        val n = s.length
        while (i < n && depth > 0) {
            when (s[i]) {
                '"' -> {
                    val parsed = readJsonString(s, i) ?: return n
                    i = parsed.second
                }
                '[' -> {
                    depth++
                    i++
                }
                ']' -> {
                    depth--
                    i++
                }
                else -> i++
            }
        }
        return i
    }

    private fun putInCache(key: String, value: String) {
        if (cache.size >= MAX_CACHE_ENTRIES) {
            // Trim ~20% oldest arbitrary keys to stay bounded in memory and on disk.
            val iterator = cache.keys.iterator()
            var removed = 0
            while (iterator.hasNext() && removed < MAX_CACHE_ENTRIES / 5) {
                iterator.next()
                iterator.remove()
                removed++
            }
        }
        cache[key] = value
        scheduleDiskFlush()
    }

    private fun scheduleDiskFlush() {
        val file = cacheFile ?: return
        if (!flushScheduled.compareAndSet(false, true)) return
        postOnMainDelayed(FLUSH_DEBOUNCE_MS) {
            flushScheduled.set(false)
            executor.execute { saveDiskCache(file) }
        }
    }

    private fun loadDiskCache(file: File) {
        runCatching {
            if (!file.isFile) return
            val props = Properties()
            InputStreamReader(FileInputStream(file), StandardCharsets.UTF_8).use { props.load(it) }
            var loaded = 0
            for (name in props.stringPropertyNames()) {
                val value = props.getProperty(name)
                if (!value.isNullOrBlank()) {
                    cache[name] = value
                    loaded++
                    if (loaded >= MAX_CACHE_ENTRIES) break
                }
            }
            LogUtil.i("Loaded $loaded cached Chinese translations from disk")
        }.onFailure { LogUtil.w("Failed to load translation cache", it) }
    }

    private fun saveDiskCache(file: File) {
        runCatching {
            val props = Properties()
            for ((k, v) in cache) {
                props.setProperty(k, v)
            }
            OutputStreamWriter(FileOutputStream(file), StandardCharsets.UTF_8).use {
                props.store(it, "CrunchyrollPlayerHook ZH Translation Cache")
            }
        }.onFailure { LogUtil.w("Failed to persist translation cache", it) }
    }

    private fun postOnMain(block: () -> Unit) {
        runCatching {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                block()
            } else {
                mainHandler.post(block)
            }
        }
    }

    private fun postOnMainDelayed(delayMs: Long, block: () -> Unit) {
        runCatching { mainHandler.postDelayed(block, delayMs) }
    }
}
