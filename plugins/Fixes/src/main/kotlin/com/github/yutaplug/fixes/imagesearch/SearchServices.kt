package com.github.yutaplug.fixes.imagesearch

import java.net.URLEncoder

/**
 * A reverse image search service. TinEye's and trace.moe's results are shown in the sheet ([TinEye], [TraceMoe]),
 * the only two with an API that answers apps without a key. The others open their own results page in the browser,
 * through the address each takes an image's link at: Google's and Bing's APIs need paid keys, and SauceNAO and IQDB
 * answer apps with a bot check.
 */
internal class SearchService(
    /** Saved in the "Search with" setting. */
    val key: String,
    val name: String,
    val about: String,
    /** The results page for an image's link, or null when the results are shown in the app. */
    private val page: String?,
) {
    val inApp: Boolean get() = page == null

    fun pageFor(imageUrl: String): String = page!! + URLEncoder.encode(imageUrl, "UTF-8")
}

internal object SearchServices {
    const val ASK = "ask"
    const val TINEYE = "tineye"
    const val TRACE_MOE = "tracemoe"

    val all = listOf(
        SearchService(TINEYE, "TinEye", "Where else it is on the web. Results right here", null),
        SearchService(TRACE_MOE, "trace.moe", "Which anime scene it's from. Results right here", null),
        SearchService("google", "Google Lens", "Opens in your browser", "https://lens.google.com/uploadbyurl?url="),
        SearchService(
            "bing",
            "Bing Visual Search",
            "Opens in your browser",
            "https://www.bing.com/images/search?view=detailv2&iss=sbi&q=imgurl:",
        ),
        SearchService("yandex", "Yandex Images", "Opens in your browser", "https://yandex.com/images/search?rpt=imageview&url="),
        SearchService("saucenao", "SauceNAO", "Art and anime. Opens in your browser", "https://saucenao.com/search.php?url="),
        SearchService("iqdb", "IQDB", "Anime art boards. Opens in your browser", "https://iqdb.org/?url="),
    )

    fun byKey(key: String?): SearchService? = all.firstOrNull { it.key == key }
}
