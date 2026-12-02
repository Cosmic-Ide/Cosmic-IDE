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
    var tabSize by remember { mutableFloatStateOf(Prefs.tabSize.toFloat()) }
    var editorTheme by remember { mutableStateOf(Prefs.editorTheme) }
    var themeRefresh by remember { mutableIntStateOf(0) }
    var themeImportError by remember { mutableStateOf<String?>(null) }
    var editorFont by remember { mutableStateOf(Prefs.editorFont) }
    var fontSelectionError by remember { mutableStateOf<String?>(null) }
    var useSpaces by remember { mutableStateOf(Prefs.useSpaces) }
    var ligatures by remember { mutableStateOf(Prefs.useLigatures) }
    var wordWrap by remember { mutableStateOf(Prefs.wordWrap) }
    var bracketAutocomplete by remember { mutableStateOf(Prefs.bracketPairAutocomplete) }
    var lineNumbers by remember { mutableStateOf(Prefs.lineNumbers) }
    var scrollbar by remember { mutableStateOf(Prefs.scrollbarEnabled) }
    var nonPrintable by remember { mutableStateOf(Prefs.nonPrintableCharacters) }
    var autoSaveEnabled by remember { mutableStateOf(Prefs.autoSaveEnabled) }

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
                        count = 5,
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
                        count = 5,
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
                        index = 2,
                        count = 5,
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
                        index = 3,
                        count = 5,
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
                        index = 4,
                        count = 5,
                    )
                }
            }

            item(key = "code_editing") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    PreferenceSectionHeader(title = "Code Editing")

                    SwitchPreference(
                        title = "Auto-save files",
                        summary = "Automatically save modified documents as you edit",
                        checked = autoSaveEnabled,
                        onCheckedChange = {
                            autoSaveEnabled = it
                            Prefs.autoSaveEnabled = it
                        },
                        index = 0,
                        count = 5,
                    )

                    SwitchPreference(
                        title = "Use spaces instead of tabs",
                        summary = "Insert space characters when indenting code",
                        checked = useSpaces,
                        onCheckedChange = {
                            useSpaces = it
                            prefs.edit { putBoolean(PreferenceKeys.EDITOR_USE_SPACES, it) }
                        },
                        index = 1,
                        count = 5,
                    )

                    SwitchPreference(
                        title = "Font ligatures",
                        summary = "Render programming ligatures when supported by the editor font",
                        checked = ligatures,
                        onCheckedChange = {
                            ligatures = it
                            prefs.edit { putBoolean(PreferenceKeys.EDITOR_LIGATURES_ENABLE, it) }
                        },
                        index = 2,
                        count = 5,
                    )

                    SwitchPreference(
                        title = "Word wrap",
                        summary = "Wrap long lines within the editor viewport",
                        checked = wordWrap,
                        onCheckedChange = {
                            wordWrap = it
                            prefs.edit { putBoolean(PreferenceKeys.EDITOR_WORDWRAP_ENABLE, it) }
                        },
                        index = 3,
                        count = 5,
                    )

                    SwitchPreference(
                        title = "Auto-close brackets & quotes",
                        summary = "Automatically insert matching closing pairs",
                        checked = bracketAutocomplete,
                        onCheckedChange = {
                            bracketAutocomplete = it
                            prefs.edit { putBoolean(PreferenceKeys.BRACKET_PAIR_AUTOCOMPLETE, it) }
                        },
                        index = 4,
                        count = 5,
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
                        count = 3,
                    )

                    SwitchPreference(
                        title = "Scrollbar",
                        summary = "Show vertical scrollbar thumb in the editor",
                        checked = scrollbar,
                        onCheckedChange = {
                            scrollbar = it
                            prefs.edit { putBoolean(PreferenceKeys.EDITOR_SCROLLBAR_SHOW, it) }
                        },
                        index = 1,
                        count = 3,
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
                        index = 2,
                        count = 3,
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
