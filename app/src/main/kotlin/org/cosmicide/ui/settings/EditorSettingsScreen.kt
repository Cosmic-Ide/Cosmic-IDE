/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.settings

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.cosmicide.common.Prefs
import org.cosmicide.editor.EditorExtensionPoints
import org.cosmicide.editor.theme.CustomEditorThemeStore
import org.cosmicide.plugin.CosmicPluginHost
import org.cosmicide.ui.settings.components.PreferenceItem
import org.cosmicide.ui.settings.components.PreferenceSectionHeader
import org.cosmicide.ui.settings.components.SingleChoicePreference
import org.cosmicide.ui.settings.components.SliderPreference
import org.cosmicide.ui.settings.components.SwitchPreference
import org.cosmicide.util.PreferenceKeys
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun EditorSettingsScreen(
    onBack: () -> Unit,
    showBackButton: Boolean = true,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember(context) {
        context.getSharedPreferences(
            context.packageName + "_preferences",
            Context.MODE_PRIVATE,
        )
    }

    var fontSize by remember { mutableFloatStateOf(Prefs.editorFontSize) }
    var lineSpacing by remember { mutableFloatStateOf(Prefs.lineSpacingMultiplier) }
    var tabSize by remember { mutableFloatStateOf(Prefs.tabSize.toFloat()) }
    var editorTheme by remember { mutableStateOf(Prefs.editorTheme) }
    var themeRefresh by remember { mutableIntStateOf(0) }
    var themeImportError by remember { mutableStateOf<String?>(null) }
    var editorFont by remember { mutableStateOf(Prefs.editorFont) }
    var fontSelectionError by remember { mutableStateOf<String?>(null) }
    var autoSaveEnabled by remember { mutableStateOf(Prefs.autoSaveEnabled) }
    var autoSaveDelayMs by remember { mutableStateOf(Prefs.autoSaveDelayMs.toString()) }
    var trimTrailingWhitespace by remember { mutableStateOf(Prefs.trimTrailingWhitespaceOnSave) }
    var insertFinalNewline by remember { mutableStateOf(Prefs.insertFinalNewlineOnSave) }
    var useSpaces by remember { mutableStateOf(Prefs.useSpaces) }
    var autoIndent by remember { mutableStateOf(Prefs.autoIndent) }
    var bracketAutocomplete by remember { mutableStateOf(Prefs.bracketPairAutocomplete) }
    var bracketMatching by remember { mutableStateOf(Prefs.bracketMatching) }
    var ligatures by remember { mutableStateOf(Prefs.useLigatures) }
    var pinchToZoom by remember { mutableStateOf(Prefs.pinchToZoom) }
    var lineNumbers by remember { mutableStateOf(Prefs.lineNumbers) }
    var relativeLineNumbers by remember { mutableStateOf(Prefs.relativeLineNumbers) }
    var highlightCurrentLine by remember { mutableStateOf(Prefs.highlightCurrentLine) }
    var codeFolding by remember { mutableStateOf(Prefs.codeFolding) }
    var indentGuides by remember { mutableStateOf(Prefs.indentGuides) }
    var printMarginColumn by remember { mutableStateOf(Prefs.printMarginColumn.toString()) }
    var scrollbar by remember { mutableStateOf(Prefs.scrollbarEnabled) }
    var nonPrintable by remember { mutableStateOf(Prefs.nonPrintableCharacters) }

    val themeStore = remember(context) { CustomEditorThemeStore(context.filesDir) }

    val themePicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    runCatching {
                        val displayName = uri.lastPathSegment
                            ?.substringAfter(':')
                            ?.takeIf { it.isNotBlank() }
                        withContext(Dispatchers.IO) {
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                themeStore.import(input, displayName ?: "Custom Theme")
                            } ?: error("The selected theme could not be opened")
                        }
                    }.onSuccess { installed ->
                        editorTheme = installed.preferenceValue
                        themeImportError = null
                        themeRefresh++
                        prefs.edit { putString(PreferenceKeys.EDITOR_THEME, installed.preferenceValue) }
                    }.onFailure { error ->
                        themeImportError = error.message ?: "Could not use the selected theme"
                    }
                }
            }
        }

    val fontPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) { installEditorFont(context, uri) }
                    }.onSuccess { path ->
                        editorFont = path
                        fontSelectionError = null
                        prefs.edit { putString(PreferenceKeys.EDITOR_FONT, path) }
                    }.onFailure { error ->
                        fontSelectionError = error.message ?: "Could not use the selected font"
                    }
                }
            }
        }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = {
            LargeTopAppBar(
                title = {
                    Text(
                        "Code Editor",
                        style = MaterialTheme.typography.headlineMediumEmphasized,
                    )
                },
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(
                            onClick = onBack,
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(key = "theme_and_typography") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    PreferenceSectionHeader(title = "Theme & Typography")

                    val builtinThemes = remember {
                        CosmicPluginHost
                            .enabledExtensions(EditorExtensionPoints.THEME_PROVIDER)
                            .mapNotNull { provider ->
                                val theme = runCatching { provider.createTheme() }.getOrNull()
                                theme?.let { provider to it }
                            }
                    }
                    val customThemes = remember(themeRefresh, themeStore) { themeStore.list() }
                    val themeOptions = remember(builtinThemes, customThemes) {
                        listOf(PreferenceKeys.EDITOR_THEME_AUTO to "Auto (Match App Theme)") +
                            builtinThemes.map { (provider, theme) ->
                                theme.name to provider.displayName
                            } + customThemes.map { theme ->
                                theme.preferenceValue to theme.name
                            }
                    }
                    val currentThemeLabel = themeOptions
                        .firstOrNull { it.first == editorTheme }
                        ?.second
                        ?: editorTheme
                    val selectedCustomThemeId = CustomEditorThemeStore.idFromPreference(editorTheme)

                    SingleChoicePreference(
                        title = "Syntax theme",
                        summary = currentThemeLabel,
                        selectedItem = editorTheme,
                        items = themeOptions,
                        onItemSelected = { value ->
                            editorTheme = value
                            prefs.edit { putString(PreferenceKeys.EDITOR_THEME, value) }
                        },
                        index = 0,
                        count = 6,
                    )

                    SliderPreference(
                        title = "Font size",
                        summary = "Adjust code text size in the editor",
                        value = fontSize,
                        valueRange = 8f..32f,
                        steps = 23,
                        valueSuffix = "sp",
                        onValueChange = {
                            val rounded = it.roundToInt().toFloat()
                            fontSize = rounded
                            prefs.edit {
                                putString(
                                    PreferenceKeys.EDITOR_FONT_SIZE,
                                    rounded.toInt().toString(),
                                )
                            }
                        },
                        index = 1,
                        count = 6,
                    )

                    SliderPreference(
                        title = "Line spacing",
                        summary = "Vertical spacing multiplier between lines",
                        value = ((lineSpacing * 10f).roundToInt() / 10f),
                        valueRange = 1.0f..2.0f,
                        steps = 9,
                        valueSuffix = "x",
                        onValueChange = {
                            val snapped = (it * 10f).roundToInt() / 10f
                            lineSpacing = snapped
                            Prefs.lineSpacingMultiplier = snapped
                        },
                        index = 2,
                        count = 6,
                    )

                    SliderPreference(
                        title = "Tab size",
                        summary = "Columns per indentation level",
                        value = tabSize,
                        valueRange = 2f..8f,
                        steps = 5,
                        onValueChange = {
                            val rounded = it.roundToInt().toFloat()
                            tabSize = rounded
                            prefs.edit {
                                putInt(PreferenceKeys.EDITOR_TAB_SIZE, rounded.toInt())
                            }
                        },
                        index = 3,
                        count = 6,
                    )

                    PreferenceItem(
                        title = "Editor font",
                        summary = fontSelectionError ?: if (editorFont.isEmpty()) {
                            "Bundled Fira Code / Noto Sans Mono • tap to choose custom"
                        } else {
                            "Custom font selected • tap to replace"
                        },
                        trailingContent = if (editorFont.isNotEmpty()) {
                            {
                                TextButton(
                                    onClick = {
                                        editorFont = ""
                                        fontSelectionError = null
                                        prefs.edit { remove(PreferenceKeys.EDITOR_FONT) }
                                    },
                                    shapes = ButtonDefaults.shapes(),
                                ) {
                                    Text("Reset")
                                }
                            }
                        } else {
                            null
                        },
                        onClick = {
                            fontPicker.launch(
                                arrayOf(
                                    "font/*",
                                    "application/x-font-ttf",
                                    "application/x-font-opentype",
                                    "application/octet-stream",
                                ),
                            )
                        },
                        index = 4,
                        count = 6,
                    )

                    PreferenceItem(
                        title = "Custom color theme",
                        summary = themeImportError
                            ?: "Import a .tmTheme, TextMate JSON, or VS Code Color Theme JSON file",
                        trailingContent = if (selectedCustomThemeId != null) {
                            {
                                TextButton(
                                    onClick = {
                                        themeStore.delete(selectedCustomThemeId)
                                        editorTheme = PreferenceKeys.EDITOR_THEME_AUTO
                                        themeImportError = null
                                        themeRefresh++
                                        prefs.edit {
                                            putString(
                                                PreferenceKeys.EDITOR_THEME,
                                                PreferenceKeys.EDITOR_THEME_AUTO,
                                            )
                                        }
                                    },
                                    shapes = ButtonDefaults.shapes(),
                                ) {
                                    Text("Remove")
                                }
                            }
                        } else {
                            null
                        },
                        onClick = {
                            themeImportError = null
                            themePicker.launch(arrayOf("*/*"))
                        },
                        index = 5,
                        count = 6,
                    )
                }
            }

            item(key = "saving_and_formatting") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    PreferenceSectionHeader(title = "Saving & Formatting")

                    SwitchPreference(
                        title = "Auto-save files",
                        summary = "Automatically save modified documents after a short delay",
                        checked = autoSaveEnabled,
                        onCheckedChange = {
                            autoSaveEnabled = it
                            Prefs.autoSaveEnabled = it
                        },
                        index = 0,
                        count = 4,
                    )

                    val delayOptions = remember {
                        listOf(
                            "500" to "500 ms",
                            "1000" to "1 second",
                            "2000" to "2 seconds",
                            "5000" to "5 seconds",
                        )
                    }
                    val currentDelayLabel = delayOptions
                        .firstOrNull { it.first == autoSaveDelayMs }
                        ?.second
                        ?: "${autoSaveDelayMs} ms"

                    SingleChoicePreference(
                        title = "Auto-save delay",
                        summary = currentDelayLabel,
                        selectedItem = autoSaveDelayMs,
                        items = delayOptions,
                        onItemSelected = { value ->
                            autoSaveDelayMs = value
                            Prefs.autoSaveDelayMs = value.toLongOrNull() ?: 1000L
                        },
                        index = 1,
                        count = 4,
                    )

                    SwitchPreference(
                        title = "Trim trailing whitespace",
                        summary = "Remove trailing spaces and tabs on each line when saving",
                        checked = trimTrailingWhitespace,
                        onCheckedChange = {
                            trimTrailingWhitespace = it
                            Prefs.trimTrailingWhitespaceOnSave = it
                        },
                        index = 2,
                        count = 4,
                    )

                    SwitchPreference(
                        title = "Insert final newline",
                        summary = "Ensure saved files end with a trailing newline",
                        checked = insertFinalNewline,
                        onCheckedChange = {
                            insertFinalNewline = it
                            Prefs.insertFinalNewlineOnSave = it
                        },
                        index = 3,
                        count = 4,
                    )
                }
            }

            item(key = "code_editing") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    PreferenceSectionHeader(title = "Code Editing")

                    SwitchPreference(
                        title = "Use spaces instead of tabs",
                        summary = "Insert space characters when indenting code",
                        checked = useSpaces,
                        onCheckedChange = {
                            useSpaces = it
                            prefs.edit { putBoolean(PreferenceKeys.EDITOR_USE_SPACES, it) }
                        },
                        index = 0,
                        count = 6,
                    )

                    SwitchPreference(
                        title = "Auto-indent on newline",
                        summary = "Preserve indentation and indent after opening braces",
                        checked = autoIndent,
                        onCheckedChange = {
                            autoIndent = it
                            Prefs.autoIndent = it
                        },
                        index = 1,
                        count = 6,
                    )

                    SwitchPreference(
                        title = "Auto-close brackets & quotes",
                        summary = "Automatically insert matching closing pairs",
                        checked = bracketAutocomplete,
                        onCheckedChange = {
                            bracketAutocomplete = it
                            prefs.edit { putBoolean(PreferenceKeys.BRACKET_PAIR_AUTOCOMPLETE, it) }
                        },
                        index = 2,
                        count = 6,
                    )

                    SwitchPreference(
                        title = "Bracket pair matching",
                        summary = "Highlight matching brackets around the cursor",
                        checked = bracketMatching,
                        onCheckedChange = {
                            bracketMatching = it
                            Prefs.bracketMatching = it
                        },
                        index = 3,
                        count = 6,
                    )

                    SwitchPreference(
                        title = "Font ligatures",
                        summary = "Render programming ligatures when supported by the editor font",
                        checked = ligatures,
                        onCheckedChange = {
                            ligatures = it
                            prefs.edit { putBoolean(PreferenceKeys.EDITOR_LIGATURES_ENABLE, it) }
                        },
                        index = 4,
                        count = 6,
                    )

                    SwitchPreference(
                        title = "Pinch to zoom",
                        summary = "Allow two-finger pinch gestures to resize editor text",
                        checked = pinchToZoom,
                        onCheckedChange = {
                            pinchToZoom = it
                            Prefs.pinchToZoom = it
                        },
                        index = 5,
                        count = 6,
                    )
                }
            }

            item(key = "workspace_chrome") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    PreferenceSectionHeader(title = "Workspace & Display")

                    SwitchPreference(
                        title = "Line numbers",
                        summary = "Show line numbers in the editor gutter",
                        checked = lineNumbers,
                        onCheckedChange = {
                            lineNumbers = it
                            prefs.edit { putBoolean(PreferenceKeys.EDITOR_LINE_NUMBERS_SHOW, it) }
                        },
                        index = 0,
                        count = 8,
                    )

                    SwitchPreference(
                        title = "Relative line numbers",
                        summary = "Show line offsets relative to the active cursor line",
                        checked = relativeLineNumbers,
                        onCheckedChange = {
                            relativeLineNumbers = it
                            Prefs.relativeLineNumbers = it
                        },
                        index = 1,
                        count = 8,
                    )

                    SwitchPreference(
                        title = "Highlight current line",
                        summary = "Subtly highlight the line containing the cursor",
                        checked = highlightCurrentLine,
                        onCheckedChange = {
                            highlightCurrentLine = it
                            Prefs.highlightCurrentLine = it
                        },
                        index = 2,
                        count = 8,
                    )

                    SwitchPreference(
                        title = "Code folding",
                        summary = "Show fold controls for blocks and regions in the gutter",
                        checked = codeFolding,
                        onCheckedChange = {
                            codeFolding = it
                            Prefs.codeFolding = it
                        },
                        index = 3,
                        count = 8,
                    )

                    SwitchPreference(
                        title = "Indent guides",
                        summary = "Draw vertical indentation guide lines",
                        checked = indentGuides,
                        onCheckedChange = {
                            indentGuides = it
                            Prefs.indentGuides = it
                        },
                        index = 4,
                        count = 8,
                    )

                    val marginOptions = remember {
                        listOf(
                            "0" to "Off",
                            "80" to "80 columns",
                            "100" to "100 columns",
                            "120" to "120 columns",
                        )
                    }
                    val currentMarginLabel = marginOptions
                        .firstOrNull { it.first == printMarginColumn }
                        ?.second
                        ?: "${printMarginColumn} columns"

                    SingleChoicePreference(
                        title = "Right margin guide",
                        summary = currentMarginLabel,
                        selectedItem = printMarginColumn,
                        items = marginOptions,
                        onItemSelected = { value ->
                            printMarginColumn = value
                            Prefs.printMarginColumn = value.toIntOrNull() ?: 0
                        },
                        index = 5,
                        count = 8,
                    )

                    SwitchPreference(
                        title = "Scrollbar",
                        summary = "Show vertical scrollbar thumb in the editor",
                        checked = scrollbar,
                        onCheckedChange = {
                            scrollbar = it
                            prefs.edit { putBoolean(PreferenceKeys.EDITOR_SCROLLBAR_SHOW, it) }
                        },
                        index = 6,
                        count = 8,
                    )

                    SwitchPreference(
                        title = "Non-printable characters",
                        summary = "Display whitespace and tab indicators in the editor",
                        checked = nonPrintable,
                        onCheckedChange = {
                            nonPrintable = it
                            prefs.edit {
                                putBoolean(PreferenceKeys.EDITOR_NON_PRINTABLE_SYMBOLS_SHOW, it)
                            }
                        },
                        index = 7,
                        count = 8,
                    )
                }
            }
        }
    }
}

private fun installEditorFont(context: Context, uri: Uri): String {
    val fontsDirectory = context.filesDir.resolve("fonts").apply { mkdirs() }
    val temporary = File(fontsDirectory, "editor-font.tmp")
    val destination = File(fontsDirectory, "editor-font")

    try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            temporary.outputStream().use(input::copyTo)
        } ?: error("The selected font could not be opened")

        Typeface.createFromFile(temporary)
        check(!destination.exists() || destination.delete()) {
            "Could not replace the existing editor font"
        }
        check(temporary.renameTo(destination)) {
            "Could not save the selected editor font"
        }
        return destination.absolutePath
    } catch (error: Throwable) {
        temporary.delete()
        throw error
    }
}
