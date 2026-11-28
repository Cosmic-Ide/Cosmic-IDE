package org.cosmicide.core.editor.sample

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Circle
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.FontDownload
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.cosmicide.core.editor.dsl.codeEditorOptions
import org.cosmicide.core.editor.folding.FoldRegion
import org.cosmicide.core.editor.gutter.GutterItem
import org.cosmicide.core.editor.span.Span
import org.cosmicide.core.editor.span.SpanStyle
import org.cosmicide.core.editor.span.SquiggleStyle
import org.cosmicide.core.editor.state.rememberCodeEditorState
import org.cosmicide.core.editor.theme.EditorTheme
import org.cosmicide.core.editor.ui.CodeEditor
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                SampleEditorScreen()
            }
        }
    }
}

@Composable
fun SampleEditorScreen() {
    val initialCode = remember {
        """
        package org.cosmicide.demo

        import java.util.concurrent.atomic.AtomicInteger

        /**
         * Sample Class to showcase Compose Native Code Editor.
         * Try: 
         * - 2-finger pinch to resize font smoothly!
         * - 1-finger swipe to pan or fast fling with momentum!
         * - Tap gutter to toggle breakpoints or fold regions!
         * - Tap to edit code with Gboard or soft keyboard!
         */
        class SampleEngine(val name: String) {
            private val counter = AtomicInteger(0)

            fun computeMetrics(iterations: Int): Long {
                var sum = 0L
                for (i in 0 until iterations) {
                    sum += i * counter.incrementAndGet()
                }
                return sum
            }

            fun displayInfo() {
                val message = "Engine name: " + name
                println(message)
                if (counter.get() > 100) {
                    println("High iteration count detected!")
                }
            }
        }

        fun main() {
            val engine = SampleEngine("V8 Turbo")
            println("Starting engine execution...")
            val result = engine.computeMetrics(50)
            println("Execution completed: " + result)
        }
        """.trimIndent()
    }

    val state = rememberCodeEditorState(initialCode)
    var isDarkTheme by remember { mutableStateOf(true) }
    var currentCursorText by remember { mutableStateOf("Ln 1, Col 1") }
    var fontMenuExpanded by remember { mutableStateOf(false) }

    val fonts = listOf(
        "Monospace" to FontFamily.Monospace,
        "Sans-Serif" to FontFamily.SansSerif,
        "Serif" to FontFamily.Serif,
        "Cursive" to FontFamily.Cursive
    )
    var selectedFontName by remember { mutableStateOf("Monospace") }

    // Initialize code fold regions and gutter items
    LaunchedEffect(Unit) {
        state.foldingModel.setRegions(
            listOf(
                FoldRegion(startLine = 5, endLine = 11),  // KDoc
                FoldRegion(startLine = 12, endLine = 28), // SampleEngine class
                FoldRegion(startLine = 15, endLine = 21), // computeMetrics fun
                FoldRegion(startLine = 23, endLine = 29), // displayInfo fun
                FoldRegion(startLine = 32, endLine = 37)  // main fun
            )
        )

        state.spanManager.addSpan(
            line = 24,
            span = Span(
                startColumn = 12,
                endColumn = 19,
                style = SpanStyle(
                    squiggleColor = Color(0xFFF38BA8),
                    squiggleStyle = SquiggleStyle.Wave
                ),
                priority = 10
            )
        )

        // Initial Gutter Items: breakpoint on line 15, bookmark on line 32
        state.gutterManager.toggleBreakpoint(15, Color(0xFFF38BA8))
        state.gutterManager.addItem(
            GutterItem(
                id = "bookmark_32",
                line = 32,
                customDraw = { bounds ->
                    val path = Path().apply {
                        moveTo(bounds.left + 3f, bounds.top + 4f)
                        lineTo(bounds.right - 3f, bounds.top + 4f)
                        lineTo(bounds.right - 3f, bounds.bottom - 4f)
                        lineTo(bounds.center.x, bounds.bottom - 8f)
                        lineTo(bounds.left + 3f, bounds.bottom - 4f)
                        close()
                    }
                    drawPath(path, Color(0xFF89B4FA))
                }
            )
        )
    }

    val options = remember {
        codeEditorOptions {
            lineNumbers = true
            codeFolding = true
            indentGuides = true
            bracketMatching = true
            autoCloseBrackets = true
            tabSize = 4
        }
    }

    val currentTheme = if (isDarkTheme) EditorTheme.CosmicDark else EditorTheme.CosmicLight

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = currentTheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // Main Top Action Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(currentTheme.gutterBackground)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { state.undo() }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Undo,
                            contentDescription = "Undo",
                            tint = currentTheme.text
                        )
                    }
                    IconButton(onClick = { state.redo() }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Redo,
                            contentDescription = "Redo",
                            tint = currentTheme.text
                        )
                    }
                    IconButton(onClick = { state.foldingModel.collapseAll() }) {
                        Icon(
                            imageVector = Icons.Rounded.UnfoldMore,
                            contentDescription = "Toggle Fold",
                            tint = currentTheme.text
                        )
                    }
                    IconButton(onClick = { state.gutterManager.toggleBreakpoint(state.cursorPosition.line) }) {
                        Icon(
                            imageVector = Icons.Rounded.Circle,
                            contentDescription = "Toggle Breakpoint",
                            tint = Color(0xFFF38BA8)
                        )
                    }
                    IconButton(
                        onClick = {
                            val sb = java.lang.StringBuilder()
                            for (i in 1..1500) {
                                sb.append("fun generatedFunction$i(index: Int) {\n    val result = index * $i\n    println(result)\n}\n\n")
                            }
                            state.buffer.setText(sb.toString())
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Speed,
                            contentDescription = "1500 Lines Stress Test",
                            tint = currentTheme.text
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    AssistChip(
                        onClick = { },
                        label = { Text(currentCursorText, color = currentTheme.text) }
                    )
                    Spacer(Modifier.width(8.dp))
                    FilledTonalIconButton(onClick = { isDarkTheme = !isDarkTheme }) {
                        Icon(
                            imageVector = if (isDarkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                            contentDescription = "Toggle Theme"
                        )
                    }
                }
            }

            // Secondary Font & Sizing Toolbar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(currentTheme.gutterBackground.copy(alpha = 0.8f))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Font Family Dropdown
                Box {
                    FilterChip(
                        selected = true,
                        onClick = { fontMenuExpanded = true },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.FontDownload,
                                contentDescription = null,
                                tint = currentTheme.text
                            )
                        },
                        label = { Text(selectedFontName, color = currentTheme.text) }
                    )
                    DropdownMenu(
                        expanded = fontMenuExpanded,
                        onDismissRequest = { fontMenuExpanded = false }
                    ) {
                        fonts.forEach { (name, family) ->
                            DropdownMenuItem(
                                text = { Text(name) },
                                onClick = {
                                    selectedFontName = name
                                    state.fontFamily = family
                                    fontMenuExpanded = false
                                }
                            )
                        }
                    }
                }

                // Font Size Adjusters
                IconButton(
                    onClick = {
                        val current = state.fontSize.value
                        state.fontSize = (current - 1f).coerceAtLeast(8f).sp
                    }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Remove,
                        contentDescription = "Decrease Font Size",
                        tint = currentTheme.text
                    )
                }

                AssistChip(
                    onClick = { },
                    label = { Text("${state.fontSize.value.roundToInt()}sp", color = currentTheme.text) }
                )

                IconButton(
                    onClick = {
                        val current = state.fontSize.value
                        state.fontSize = (current + 1f).coerceAtMost(36f).sp
                    }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Increase Font Size",
                        tint = currentTheme.text
                    )
                }

                // Space Width Adjusters
                IconButton(
                    onClick = {
                        val current = state.spaceWidthMultiplier
                        state.spaceWidthMultiplier = ((current - 0.1f) * 10f).roundToInt() / 10f.coerceIn(0.5f, 3.0f)
                        val clamped = state.spaceWidthMultiplier.coerceIn(0.5f, 3.0f)
                        state.spaceWidthMultiplier = (clamped * 10f).roundToInt() / 10f
                    }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Remove,
                        contentDescription = "Decrease Space Width",
                        tint = currentTheme.text
                    )
                }

                AssistChip(
                    onClick = { state.spaceWidthMultiplier = 1.0f },
                    label = {
                        val formatted = (state.spaceWidthMultiplier * 10f).roundToInt() / 10f
                        Text("Space: ${formatted}x", color = currentTheme.text)
                    }
                )

                IconButton(
                    onClick = {
                        val current = state.spaceWidthMultiplier
                        val next = ((current + 0.1f) * 10f).roundToInt() / 10f
                        state.spaceWidthMultiplier = next.coerceIn(0.5f, 3.0f)
                    }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Increase Space Width",
                        tint = currentTheme.text
                    )
                }

                // Line Spacing Adjusters
                IconButton(
                    onClick = {
                        val current = state.lineSpacingMultiplier
                        val next = ((current - 0.1f) * 10f).roundToInt() / 10f
                        state.lineSpacingMultiplier = next.coerceIn(0.8f, 3.0f)
                    }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Remove,
                        contentDescription = "Decrease Line Spacing",
                        tint = currentTheme.text
                    )
                }

                AssistChip(
                    onClick = { state.lineSpacingMultiplier = 1.0f },
                    label = {
                        val formatted = (state.lineSpacingMultiplier * 10f).roundToInt() / 10f
                        Text("Line: ${formatted}x", color = currentTheme.text)
                    }
                )

                IconButton(
                    onClick = {
                        val current = state.lineSpacingMultiplier
                        val next = ((current + 0.1f) * 10f).roundToInt() / 10f
                        state.lineSpacingMultiplier = next.coerceIn(0.8f, 3.0f)
                    }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Increase Line Spacing",
                        tint = currentTheme.text
                    )
                }

                Text(
                    text = "• Pinch to zoom | Fast fling | Tap gutter for breakpoints",
                    style = MaterialTheme.typography.bodySmall,
                    color = currentTheme.gutterText
                )
            }

            // Editor
            CodeEditor(
                state = state,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                theme = currentTheme,
                options = options,
                onCursorChange = { pos ->
                    currentCursorText = "Ln ${pos.line + 1}, Col ${pos.column + 1}"
                }
            )
        }
    }
}
