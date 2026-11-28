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
}
