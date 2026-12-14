package com.cogsack.app.tools.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlCleanerTest {

    private val cleaner = HtmlCleaner()

    private val articleHtml = """
        <html>
          <head><title>Test Article Title</title></head>
          <body>
            <nav>Home | About | SecretNavWord</nav>
            <script>var secretScriptWord = 1;</script>
            <style>.x { color: red; }</style>
            <article>
              <h1>Main Heading</h1>
              <p>First paragraph with <a href="/relative-page">a link</a> inside.</p>
              <ul>
                <li>Item one</li>
                <li>Item two</li>
              </ul>
            </article>
            <footer>FooterJunkText</footer>
          </body>
        </html>
    """.trimIndent()

    @Test
    fun clean_extractsTitleAndArticleMarkdown() {
        val page = cleaner.clean(articleHtml, "https://example.com/news/story")
        assertEquals("Test Article Title", page.title)
        // Flexmark emits Setext h1 by default: heading text + '=' underline.
        assertTrue(page.markdown.contains("Main Heading\n============"))
        assertTrue(page.markdown.contains("First paragraph"))
        assertTrue(page.markdown.contains("Item one"))
        assertTrue(page.markdown.contains("Item two"))
    }

    @Test
    fun clean_stripsNavScriptStyleAndFooterClutter() {
        val page = cleaner.clean(articleHtml, "https://example.com/news/story")
        assertFalse(page.markdown.contains("SecretNavWord"))
        assertFalse(page.markdown.contains("secretScriptWord"))
        assertFalse(page.markdown.contains("FooterJunkText"))
    }

    @Test
    fun clean_fallsBackToMainThenBodyWithoutArticle() {
        val html = """
            <html><head><title>T</title></head><body>
            <main><h2>Main Only Heading</h2><p>Main body text.</p></main>
            </body></html>
        """.trimIndent()
        val page = cleaner.clean(html, "https://example.com/")
        // Setext h2: heading text + '-' underline.
        assertTrue(page.markdown.contains("Main Only Heading\n---------------"))
        assertTrue(page.markdown.contains("Main body text."))
    }

    @Test
    fun clean_handlesMissingTitle() {
        val html = "<html><body><article><p>Untitled body.</p></article></body></html>"
        val page = cleaner.clean(html, "https://example.com/")
        assertEquals(null, page.title)
        assertTrue(page.markdown.contains("Untitled body."))
    }

    @Test
    fun clean_resolvesRelativeLinksAgainstBaseUri() {
        val page = cleaner.clean(articleHtml, "https://example.com/news/story")
        assertTrue(
            "relative link should resolve against base URI, got: ${page.markdown}",
            page.markdown.contains("https://example.com/relative-page"),
        )
    }
}
