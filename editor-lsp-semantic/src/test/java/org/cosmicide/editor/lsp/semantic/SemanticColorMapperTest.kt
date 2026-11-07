/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp.semantic

import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SemanticColorMapperTest {

    @Test
    fun `resolveStyle maps standard token types to correct color scheme ids`() {
        val mapper = SemanticColorMapper()

        val typeToken = SemanticToken(0, 0, 5, "type")
        val functionToken = SemanticToken(0, 0, 8, "function")
        val variableToken = SemanticToken(0, 0, 3, "variable")
        val propertyToken = SemanticToken(0, 0, 4, "property")
        val keywordToken = SemanticToken(0, 0, 3, "keyword")
        val commentToken = SemanticToken(0, 0, 7, "comment")
        val operatorToken = SemanticToken(0, 0, 1, "operator")
        val unknownToken = SemanticToken(0, 0, 4, "unknownType")

        assertEquals(EditorColorScheme.IDENTIFIER_NAME, TextStyle.getForegroundColorId(mapper.resolveStyle(typeToken)))
        assertEquals(EditorColorScheme.FUNCTION_NAME, TextStyle.getForegroundColorId(mapper.resolveStyle(functionToken)))
        assertEquals(EditorColorScheme.IDENTIFIER_VAR, TextStyle.getForegroundColorId(mapper.resolveStyle(variableToken)))
        assertEquals(EditorColorScheme.ATTRIBUTE_NAME, TextStyle.getForegroundColorId(mapper.resolveStyle(propertyToken)))
        assertEquals(EditorColorScheme.KEYWORD, TextStyle.getForegroundColorId(mapper.resolveStyle(keywordToken)))
        assertEquals(EditorColorScheme.COMMENT, TextStyle.getForegroundColorId(mapper.resolveStyle(commentToken)))
        assertEquals(EditorColorScheme.OPERATOR, TextStyle.getForegroundColorId(mapper.resolveStyle(operatorToken)))
        assertEquals(EditorColorScheme.TEXT_NORMAL, TextStyle.getForegroundColorId(mapper.resolveStyle(unknownToken)))
    }

    @Test
    fun `resolveStyle applies modifiers correctly`() {
        val mapper = SemanticColorMapper()
        val legendModifiers = listOf("declaration", "static", "deprecated", "readonly")

        // 1. Deprecated should add strikethrough
        // modifier bit 2 (1 shl 2 = 4)
        val deprecatedToken = SemanticToken(0, 0, 4, "function", 1 shl 2)
        val depStyle = mapper.resolveStyle(deprecatedToken, legendModifiers)
        assertTrue(TextStyle.isStrikeThrough(depStyle))
        assertFalse(TextStyle.isBold(depStyle))

        // 2. Static should add italic
        // modifier bit 1 (1 shl 1 = 2)
        val staticToken = SemanticToken(0, 0, 6, "variable", 1 shl 1)
        val staticStyle = mapper.resolveStyle(staticToken, legendModifiers)
        assertTrue(TextStyle.isItalics(staticStyle))
        assertFalse(TextStyle.isBold(staticStyle))

        // 3. Declaration on class/function/method should be bold
        // modifier bit 0 (1 shl 0 = 1)
        val declClassToken = SemanticToken(0, 0, 5, "class", 1 shl 0)
        val declStyle = mapper.resolveStyle(declClassToken, legendModifiers)
        assertTrue(TextStyle.isBold(declStyle))

        // 4. Parameter type should be italic
        val paramToken = SemanticToken(0, 0, 3, "parameter")
        val paramStyle = mapper.resolveStyle(paramToken, legendModifiers)
        assertTrue(TextStyle.isItalics(paramStyle))

        // 5. Readonly variable maps to LITERAL color
        // modifier bit 3 (1 shl 3 = 8)
        val readonlyVarToken = SemanticToken(0, 0, 3, "variable", 1 shl 3)
        val readonlyStyle = mapper.resolveStyle(readonlyVarToken, legendModifiers)
        assertEquals(EditorColorScheme.LITERAL, TextStyle.getForegroundColorId(readonlyStyle))
    }

    @Test
    fun `resolveStyle honors custom type color overrides`() {
        val customColors = mapOf("variable" to EditorColorScheme.HTML_TAG)
        val mapper = SemanticColorMapper(customTypeColors = customColors)

        val varToken = SemanticToken(0, 0, 3, "variable")
        val style = mapper.resolveStyle(varToken)
        assertEquals(EditorColorScheme.HTML_TAG, TextStyle.getForegroundColorId(style))
    }

    @Test
    fun `resolveStyle caches results and clearCache resets cache`() {
        val mapper = SemanticColorMapper()
        val token = SemanticToken(0, 0, 5, "function")

        val style1 = mapper.resolveStyle(token)
        val style2 = mapper.resolveStyle(token)
        assertEquals(style1, style2)

        mapper.clearCache()
        val style3 = mapper.resolveStyle(token)
        assertEquals(style1, style3)
    }

    @Test
    fun `resolveStyle resolves colors from TextMate theme when available`() {
        val rule = org.eclipse.tm4e.core.internal.theme.ParsedThemeRule(
            "entity.name.function",
            null,
            0,
            0,
            "#61AFEF",
            null
        )
        val theme =
            org.eclipse.tm4e.core.internal.theme.Theme.createFromParsedTheme(listOf(rule), null)
        val mapper = SemanticColorMapper(themeSupplier = { theme })

        val funcToken = SemanticToken(0, 0, 8, "function")
        val style = mapper.resolveStyle(funcToken)
        val colorId = TextStyle.getForegroundColorId(style)

        assertTrue("Expected colorId >= 255 for TextMate theme, got $colorId", colorId >= 255)
    }
}
