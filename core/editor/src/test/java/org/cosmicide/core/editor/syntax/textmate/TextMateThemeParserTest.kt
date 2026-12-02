/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.syntax.textmate

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class TextMateThemeParserTest {

    @Test
    fun parsesJsonThemeGlobalAndScopeSettings() {
        val theme = TextMateThemeParser.parse(JSON_THEME)

        assertEquals("Test Theme", theme.name)
        assertEquals("#101820", theme.globalSettings["background"])
        assertEquals(Color(0xFFCC7832), theme.scopeStyles["keyword"]?.color)
        assertEquals(FontStyle.Italic, theme.scopeStyles["keyword"]?.fontStyle)
    }

    @Test
    fun parsesStandardXmlPlistTheme() {
        val theme = TextMateThemeParser.parse(PLIST_THEME)

        assertEquals("Plist Theme", theme.name)
        assertEquals("#FFFFFF", theme.globalSettings["background"])
        assertEquals(Color(0xFF008000), theme.scopeStyles["string"]?.color)
    }

    @Test
    fun longestMatchingScopeWins() {
        val theme = TextMateThemeParser.parse(JSON_THEME).toEditorTheme()

        assertEquals(
            Color(0xFFCC7832),
            theme.styleForScope("keyword")?.color,
        )
        assertEquals(
            Color(0xFFFF0000),
            theme.styleForScope("keyword.control.conditional")?.color,
        )
        assertNull(theme.styleForScope("unmapped.scope"))
    }

    @Test
    fun mapsThemeScopesToEditorAndSemanticTokens() {
        val theme = TextMateThemeParser.parse(JSON_THEME).toEditorTheme(preferDark = false)

        assertEquals("Test Theme", theme.name)
        assertEquals(Color(0xFF101820), theme.background)
        assertEquals(Color(0xFFF0F0F0), theme.text)
        assertNotNull(theme.styleForTreeSitterCapture("@function"))
        assertEquals(Color(0xFFCC7832), theme.styleForSemanticToken("keyword")?.color)
    }

    @Test
    fun parsesVsCodeColorThemeJsonWithJsoncAndSemanticColors() {
        val theme = TextMateThemeParser.parse(VSCODE_THEME)

        assertEquals("VS Code Theme", theme.name)
        assertEquals("#FF1F1F1F", theme.globalSettings["background"])
        assertEquals("#FFD4D4D4", theme.globalSettings["foreground"])
        assertEquals("#AA264F78", theme.globalSettings["selection"])
        assertEquals(Color(0xFF6A9955), theme.scopeStyles["comment"]?.color)
        assertEquals(FontStyle.Italic, theme.scopeStyles["comment"]?.fontStyle)
        assertEquals(Color(0xFFC586C0), theme.scopeStyles["keyword.control"]?.color)
        assertEquals(Color(0xFFAF00DB), theme.scopeStyles["newoperator"]?.color)
        assertEquals(Color(0xFF9CDCFE), theme.scopeStyles["readonly"]?.color)

        val editorTheme = theme.toEditorTheme()
        assertEquals(Color(0xFF1F1F1F), editorTheme.background)
        assertEquals(Color(0xFFD4D4D4), editorTheme.text)
        assertEquals(Color(0xAA264F78), editorTheme.selectionColor)
        assertEquals(Color(0xFF404040), editorTheme.indentGuideColor)
        assertEquals(Color(0xFF6E7681), editorTheme.gutterText)
        assertEquals(Color(0xFFAF00DB), editorTheme.styleForSemanticToken("newOperator")?.color)
        assertEquals(Color(0xFF9CDCFE), editorTheme.styleForSemanticToken("variable.readonly")?.color)
    }

    @Test
    fun usesVsCodeThemeTypeWhenBackgroundIsAbsent() {
        val theme = TextMateThemeParser.parse(LIGHT_VSCODE_THEME).toEditorTheme()

        assertEquals(Color(0xFFEFF1F5), theme.background)
    }

    @Test
    fun rejectsUnsupportedContent() {
        try {
            TextMateThemeParser.parse("plain text")
            fail("Expected invalid theme to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    private companion object {
        const val JSON_THEME = """
            {
              "name": "Test Theme",
              "settings": [
                {
                  "settings": {
                    "background": "#101820",
                    "foreground": "#F0F0F0",
                    "caret": "#FF0000"
                  }
                },
                {
                  "scope": "keyword, storage",
                  "settings": { "foreground": "#CC7832", "fontStyle": "bold italic" }
                },
                {
                  "scope": "keyword.control",
                  "settings": { "foreground": "#FF0000" }
                },
                {
                  "scope": "entity.name.function",
                  "settings": { "foreground": "#FFC66D" }
                }
              ]
            }
        """

        const val VSCODE_THEME = """
            {
              // VS Code Color Theme JSON
              "${'$'}schema": "vscode://schemas/color-theme",
              "name": "VS Code Theme",
              "type": "dark",
              "colors": {
                "editor.background": "#1F1F1FFF",
                "editor.foreground": "#D4D4D4",
                "editorCursor.foreground": "#AEAFAD",
                "editor.selectionBackground": "#264F78AA",
                "editor.lineHighlightBackground": "#282828",
                "editorLineNumber.foreground": "#6E7681",
                "editorIndentGuide.background1": "#404040",
              },
              "tokenColors": [
                {
                  "name": "Comments",
                  "scope": ["comment", "punctuation.definition.comment"],
                  "settings": { "foreground": "#6A9955", "fontStyle": "italic" }
                },
                {
                  "scope": "keyword.control",
                  "settings": { "foreground": "#C586C0", "fontStyle": "bold italic" }
                },
              ],
              "semanticTokenColors": {
                "newOperator": "#AF00DB",
                "variable.readonly": { "foreground": "#9CDCFE", "italic": true },
              }
            }
        """

        const val LIGHT_VSCODE_THEME = """
            {
              "name": "Light VS",
              "type": "light",
              "colors": {},
              "tokenColors": []
            }
        """

        const val PLIST_THEME = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
            <plist version="1.0">
              <dict>
                <key>name</key>
                <string>Plist Theme</string>
                <key>settings</key>
                <array>
                  <dict>
                    <key>settings</key>
                    <dict>
                      <key>background</key>
                      <string>#FFFFFF</string>
                      <key>foreground</key>
                      <string>#333333</string>
                    </dict>
                  </dict>
                  <dict>
                    <key>scope</key>
                    <string>string</string>
                    <key>settings</key>
                    <dict>
                      <key>foreground</key>
                      <string>#008000</string>
                    </dict>
                  </dict>
                </array>
              </dict>
            </plist>
        """
    }
}
