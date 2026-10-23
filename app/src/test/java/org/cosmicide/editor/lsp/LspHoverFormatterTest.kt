/*
 * Cosmic IDE - An Android IDE for mobile development
 * Copyright (C) 2026 Cosmic IDE Open Source Project
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp

import org.eclipse.lsp4j.Hover
import org.eclipse.lsp4j.MarkedString
import org.eclipse.lsp4j.MarkupContent
import org.eclipse.lsp4j.MarkupKind
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LspHoverFormatterTest {

    @Test
    fun `formatMarkedString wraps unfenced code in code block`() {
        val ms = MarkedString("java", "public void test()")
        val result = LspHoverFormatter.formatMarkedString(ms)
        assertEquals("```java\npublic void test()\n```", result)
    }

    @Test
    fun `formatMarkedString does not double fence already fenced code`() {
        val ms = MarkedString("java", "```java\npublic void test()\n```")
        val result = LspHoverFormatter.formatMarkedString(ms)
        assertEquals("```java\npublic void test()\n```", result)
    }

    @Test
    fun `normalizeHtml converts pre and code blocks to markdown code fences`() {
        val html = "<pre><code class=\"language-java\">List&lt;String&gt; list = new ArrayList&lt;&gt;();</code></pre>"
        val result = LspHoverFormatter.normalizeHtml(html)
        assertTrue(result.contains("```java\nList<String> list = new ArrayList<>();\n```"))
    }

    @Test
    fun `normalizeHtml converts javadoc code and link tags`() {
        val html = "Returns {@code List&lt;T&gt;} using {@link Collections#emptyList()}."
        val result = LspHoverFormatter.normalizeHtml(html)
        assertEquals("Returns `List<T>` using `Collections#emptyList()`.", result)
    }

    @Test
    fun `normalizeHtml converts paragraphs and entities`() {
        val html = "Line 1<p>Line 2&nbsp;with&nbsp;spaces &amp; quotes &quot;hello&quot;</p>"
        val result = LspHoverFormatter.normalizeHtml(html)
        assertEquals("Line 1\n\nLine 2 with spaces & quotes \"hello\"", result)
    }

    @Test
    fun `format hover with MarkedString list normalizes javadoc`() {
        val signature = MarkedString("java", "public static void println(String x)")
        val javadoc = "Prints a String.<p>Parameters: <code>x</code> - the string"
        val hover = Hover(listOf(Either.forRight(signature), Either.forLeft(javadoc)))

        val formatted = LspHoverFormatter.format(hover)
        assertTrue(formatted.contains("```java\npublic static void println(String x)\n```"))
        assertTrue(formatted.contains("`x`"))
        assertTrue(!formatted.contains("<code>"))
    }

    @Test
    fun `format hover with MarkupContent markdown cleans embedded html`() {
        val markdown = "```java\npublic int getCount()\n```\nReturns count with <code>size</code> &nbsp;&gt; 0"
        val hover = Hover(MarkupContent(MarkupKind.MARKDOWN, markdown))

        val formatted = LspHoverFormatter.format(hover)
        assertTrue(formatted.contains("`size`"))
        assertTrue(formatted.contains("> 0"))
        assertTrue(!formatted.contains("<code>"))
    }

    @Test
    fun `format hover with MarkupContent plaintext code wraps in fence`() {
        val plaintext = "fun calculate(x: Int, y: Int): Int"
        val hover = Hover(MarkupContent(MarkupKind.PLAINTEXT, plaintext))

        val formatted = LspHoverFormatter.format(hover)
        assertEquals("```\nfun calculate(x: Int, y: Int): Int\n```", formatted)
    }

    @Test
    fun `parseCodeFence parses language and multiline code accurately`() {
        val block = "```kotlin\nval a = 1\nval b = 2\n```"
        val parsed = parseCodeFence(block)
        assertEquals("kotlin", parsed.language)
        assertEquals("val a = 1\nval b = 2", parsed.code)
    }

    @Test
    fun `parseCodeFence handles unfenced single line`() {
        val block = "```\nplain code\n```"
        val parsed = parseCodeFence(block)
        assertEquals(null, parsed.language)
        assertEquals("plain code", parsed.code)
    }

    @Test
    fun `formatPlainText separates code signature from description`() {
        val plaintext = "public static void println(String x)\nPrints a String and terminates line.\nParameters:\n  x - string"
        val formatted = LspHoverFormatter.formatPlainText(plaintext)
        assertTrue(formatted.startsWith("```\npublic static void println(String x)\n```"))
        assertTrue(formatted.contains("\n\nPrints a String and terminates line."))
        assertTrue(!formatted.contains("```\npublic static void println(String x)\nPrints"))
    }

    @Test
    fun `normalizeMarkdown separates description embedded in code fence`() {
        val markdown = "```java\npublic String getName()\n\nReturns the name of this object.\n```"
        val formatted = LspHoverFormatter.normalizeMarkdown(markdown)
        assertEquals("```java\npublic String getName()\n```\n\nReturns the name of this object.", formatted)
    }

    @Test
    fun `normalizeDocstringSections formats Python Sphinx docstrings`() {
        val doc = """
            Connect to the specified server.
            
            :param host: Target server hostname
            :type host: str
            :param int port: Target server port number
            :return: Active connection object
            :rtype: Connection
            :raises ConnectionError: When network is unreachable
        """.trimIndent()

        val result = LspHoverFormatter.normalizeDocstringSections(doc)

        assertTrue(result.contains("**Parameters:**"))
        assertTrue(result.contains("- `host` *(str)*: Target server hostname"))
        assertTrue(result.contains("- `port` *(int)*: Target server port number"))
        assertTrue(result.contains("**Returns:**"))
        assertTrue(result.contains("- *(Connection)*: Active connection object"))
        assertTrue(result.contains("**Raises:**"))
        assertTrue(result.contains("- `ConnectionError`: When network is unreachable"))
    }

    @Test
    fun `normalizeDocstringSections formats Python Google-style docstrings`() {
        val doc = """
            Send an HTTP request.
            
            Args:
                url (str): Target web address.
                timeout (int): Timeout in seconds.
                    Defaults to 10.
            
            Returns:
                Response: The HTTP response.
            
            Raises:
                ValueError: If the URL is malformed.
        """.trimIndent()

        val result = LspHoverFormatter.normalizeDocstringSections(doc)

        assertTrue(result.contains("**Parameters:**"))
        assertTrue(result.contains("- `url` *(str)*: Target web address."))
        assertTrue(result.contains("- `timeout` *(int)*: Timeout in seconds. Defaults to 10."))
        assertTrue(result.contains("**Returns:**"))
        assertTrue(result.contains("- *(Response)*: The HTTP response."))
        assertTrue(result.contains("**Raises:**"))
        assertTrue(result.contains("- `ValueError`: If the URL is malformed."))
    }

    @Test
    fun `normalizeDocstringSections formats NumPy-style docstrings`() {
        val doc = """
            Compute matrix dot product.
            
            Parameters
            ----------
            a : ndarray
                First matrix.
            b : ndarray
                Second matrix.
            
            Returns
            -------
            ndarray
                Product matrix.
            
            Raises
            ------
            ValueError : If shape mismatch.
        """.trimIndent()

        val result = LspHoverFormatter.normalizeDocstringSections(doc)

        assertTrue(result.contains("**Parameters:**"))
        assertTrue(result.contains("- `a` *(ndarray)*: First matrix."))
        assertTrue(result.contains("- `b` *(ndarray)*: Second matrix."))
        assertTrue(result.contains("**Returns:**"))
        assertTrue(result.contains("- *(ndarray)*: Product matrix."))
        assertTrue(result.contains("**Raises:**"))
        assertTrue(result.contains("- `ValueError`: If shape mismatch."))
    }

    @Test
    fun `normalizeDocstringSections formats Javadoc and generics`() {
        val doc = """
            Processes items in a collection.
            
            @param <T> the type parameter
            @param items the list of items
            @return number of processed items
            @throws IllegalArgumentException if items is null
        """.trimIndent()

        val result = LspHoverFormatter.normalizeDocstringSections(doc)

        assertTrue(result.contains("**Parameters:**"))
        assertTrue(result.contains("- `<T>`: the type parameter"))
        assertTrue(result.contains("- `items`: the list of items"))
        assertTrue(result.contains("**Returns:**"))
        assertTrue(result.contains("- number of processed items"))
        assertTrue(result.contains("**Raises:**"))
        assertTrue(result.contains("- `IllegalArgumentException`: if items is null"))
    }
}

