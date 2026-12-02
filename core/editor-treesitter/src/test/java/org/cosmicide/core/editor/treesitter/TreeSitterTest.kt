package org.cosmicide.core.editor.treesitter

import org.cosmicide.core.editor.theme.EditorTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TreeSitterTest {

    @Test
    fun testLanguageRegistryDynamic() {
        TreeSitterLanguageRegistry.clear()
        assertFalse(TreeSitterLanguageRegistry.isLanguageRegistered("custom"))

        TreeSitterLanguageRegistry.registerExtensions("custom", "cstm", "customext")
        assertEquals(null, TreeSitterLanguageRegistry.getLanguageForExtension("cstm"))

        TreeSitterLanguageRegistry.clear()
        assertNull(TreeSitterLanguageRegistry.getLanguage("custom"))
    }

    @Test
    fun testScopeMapperDarkAndLightTheme() {
        val darkTheme = EditorTheme.CosmicDark
        val lightTheme = EditorTheme.CosmicLight

        val keywordStyleDark = TreeSitterThemeScopeMapper.resolveStyle("keyword", darkTheme)
        val keywordStyleLight = TreeSitterThemeScopeMapper.resolveStyle("keyword", lightTheme)
        assertNotNull(keywordStyleDark.color)
        assertNotNull(keywordStyleLight.color)

        val commentStyleDark = TreeSitterThemeScopeMapper.resolveStyle("comment", darkTheme)
        val commentStyleLight = TreeSitterThemeScopeMapper.resolveStyle("comment", lightTheme)
        assertNotNull(commentStyleDark.color)
        assertNotNull(commentStyleLight.color)

        val functionStyleDark = TreeSitterThemeScopeMapper.resolveStyle("function.method", darkTheme)
        assertNotNull(functionStyleDark.color)

        val stringStyleDark = TreeSitterThemeScopeMapper.resolveStyle("string", darkTheme)
        assertNotNull(stringStyleDark.color)
    }

    @Test
    fun testUtf8ByteOffsetAndColumnMappingWithUnicode() {
        // 'é' is 2 UTF-8 bytes (1 UTF-16 char); '🚀' is 4 UTF-8 bytes (2 UTF-16 chars)
        val buffer = org.cosmicide.core.editor.model.TextBuffer("val café = \"🚀\"\nval x = 1")
        // Line 0: "val caf" (7 bytes) + "é" (2 bytes) + " = \"" (4 bytes) + "🚀" (4 bytes) + "\"" (1 byte) = 18 bytes + '\n' = 19 bytes
        val line1StartByte = TreeSitterHighlighter.computeUtf8ByteOffset(buffer, 1, 0)
        assertEquals(19, line1StartByte)

        val line0 = buffer.getLine(0)
        // UTF-8 byte 9 is right after "val café" -> UTF-16 char index 8
        assertEquals(8, TreeSitterHighlighter.utf8ByteColToCharCol(line0, 9))
        // UTF-8 byte 17 is right after "🚀" -> UTF-16 char index 14 (2 surrogate chars for emoji)
        assertEquals(14, TreeSitterHighlighter.utf8ByteColToCharCol(line0, 17))
        // End column bytes for multiline insertion
        assertEquals(5, TreeSitterHighlighter.utf8EndColumnBytes(4, "abc\n12345"))
        assertEquals(7, TreeSitterHighlighter.utf8EndColumnBytes(4, "abc"))
    }
}
