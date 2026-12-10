package com.cogsack.app.tools.web

import com.vladsch.flexmark.html2md.converter.FlexmarkHtmlConverter
import org.jsoup.Jsoup

/** Cleaned page content before untrusted-data wrapping (see [Fetcher]). */
data class CleanedPage(
    val title: String?,
    val markdown: String,
)

/**
 * HTML → compact markdown pipeline (ADR-0007). Jsoup only parses and cleans;
 * it is not a converter. Actual HTML→Markdown is flexmark-java's
 * `flexmark-html2md-converter`.
 *
 * Pipeline: parse with the page URL as base URI (relative links resolved
 * below) → strip script/style/nav/footer/header/forms/cookie banners →
 * take `article`, else `main`, else `body` → convert → collapse
 * blank-line runs. Flexmark emits Setext-style h1/h2 headings
 * (`Title` underlined with `=`/`-`); that is valid CommonMark and the
 * app renderer handles it.
 *
 * jsoup does not execute JavaScript, so JS-rendered content is absent —
 * accepted for v1 (most documentation/article pages are server-rendered).
 */
class HtmlCleaner {

    fun clean(html: String, baseUri: String): CleanedPage {
        val doc = Jsoup.parse(html, baseUri)
        doc.select(REMOVE_SELECTOR).remove()
        val content = doc.selectFirst("article")
            ?: doc.selectFirst("main")
            ?: doc.body()
        absolutizeLinks(content)
        val title = doc.title().trim().ifBlank { null }
        // A fresh converter per call: fetches are user-triggered and infrequent,
        // and this avoids any question about converter thread-safety.
        val markdown = FlexmarkHtmlConverter.builder().build().convert(content.html())
        return CleanedPage(title = title, markdown = normalize(markdown))
    }

    /**
     * Rewrites href/src to absolute URLs against the page base URI. Jsoup
     * parses with a base URI but serializes raw attributes, and flexmark
     * copies hrefs verbatim — without this step links stay relative and
     * break outside the source page. Unresolvable values (e.g. `javascript:`)
     * keep their original attribute.
     */
    private fun absolutizeLinks(content: org.jsoup.nodes.Element) {
        content.select("a[href]").forEach { link ->
            val absolute = link.absUrl("href")
            if (absolute.isNotBlank()) link.attr("href", absolute)
        }
        content.select("img[src]").forEach { img ->
            val absolute = img.absUrl("src")
            if (absolute.isNotBlank()) img.attr("src", absolute)
        }
    }

    private fun normalize(markdown: String): String =
        markdown.replace(Regex("\n{3,}"), "\n\n").trim()

    companion object {
        const val REMOVE_SELECTOR: String =
            "script, style, noscript, nav, footer, header, iframe, form, .cookie-banner"
    }
}
