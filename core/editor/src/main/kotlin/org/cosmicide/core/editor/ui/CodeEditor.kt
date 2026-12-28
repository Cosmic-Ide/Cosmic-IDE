package org.cosmicide.core.editor.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange as ComposeTextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.cosmicide.core.editor.layout.LineMetrics
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.core.editor.theme.EditorTheme
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * Idiomatic Compose-native code editor.
 *
 * Provides virtualized 2D rendering, native code folding, line-bucketed span highlighting,
 * full IME text editing, smooth single-finger scrolling with momentum fling, and real-time
 * 2-finger pinch-to-zoom font resizing.
 */
@Composable
fun CodeEditor(
    state: EditorState,
    modifier: Modifier = Modifier,
    theme: EditorTheme = EditorTheme.CosmicDark,
    options: CodeEditorOptions = CodeEditorOptions.Default,
    selectionActions: List<SelectionAction>? = null,
    onCursorChange: ((TextPosition) -> Unit)? = null,
    onLongPress: ((TextPosition) -> Unit)? = null,
) {
    state.isReadOnly = options.readOnly
    val textMeasurer = rememberTextMeasurer()
    val renderer = remember(theme) { CodeEditorRenderer(textMeasurer, theme) }
    val textFieldFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    val clipboardManager = LocalContext.current.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    val coroutineScope = rememberCoroutineScope()
    var flingJob by remember { mutableStateOf<Job?>(null) }
    var isDraggingSelection by remember { mutableStateOf(false) }
    var pinchScale by remember(state) { mutableFloatStateOf(1f) }
    var isPinching by remember(state) { mutableStateOf(false) }

    val effectiveSelectionActions =
        remember(selectionActions, options.customSelectionActions, clipboardManager) {
            selectionActions
                ?: (SelectionAction.defaultActions(clipboardManager) + options.customSelectionActions)
        }

    val effectiveLineSpacingMultiplier = if (state.lineSpacingMultiplier != 1.0f) {
        state.lineSpacingMultiplier
    } else {
        options.lineSpacingMultiplier
    }
    val effectiveLineSpacingExtra = if (state.lineSpacingExtra != 0f) {
        state.lineSpacingExtra
    } else {
        options.lineSpacingExtra
    }
    val effectiveSpaceWidthMultiplier = if (state.spaceWidthMultiplier != 1.0f) {
        state.spaceWidthMultiplier
    } else {
        options.spaceWidthMultiplier
    }

    renderer.spaceWidthMultiplier = effectiveSpaceWidthMultiplier
    renderer.useLigatures = options.useLigatures

    val effectiveFontFamily = remember(state.fontFamily, theme.textStyle.fontFamily) {
        val themeFont = theme.textStyle.fontFamily
        if (state.fontFamily == androidx.compose.ui.text.font.FontFamily.Monospace &&
            themeFont != null &&
            themeFont != androidx.compose.ui.text.font.FontFamily.Monospace
        ) {
            themeFont
        } else {
            state.fontFamily
        }
    }
    if (state.fontFamily != effectiveFontFamily) {
        state.fontFamily = effectiveFontFamily
    }

    // Dynamically calculate metrics based on state.fontSize, state.fontFamily, theme.text color, line spacing, and space width
    val activeTextStyle = remember(theme.textStyle, state.fontSize, effectiveFontFamily, theme.text, options.useLigatures) {
        theme.textStyle.copy(
            color = theme.text,
            fontSize = state.fontSize,
            fontFamily = effectiveFontFamily,
            fontFeatureSettings = if (options.useLigatures) null else "liga 0, calt 0",
        )
    }

    val metrics = remember(
        activeTextStyle,
        effectiveLineSpacingMultiplier,
        effectiveLineSpacingExtra,
        effectiveSpaceWidthMultiplier
    ) {
        renderer.lineLayoutCache.clear()
        LineMetrics.measure(
            textMeasurer = textMeasurer,
            textStyle = activeTextStyle,
            lineSpacingMultiplier = effectiveLineSpacingMultiplier,
            lineSpacingExtra = effectiveLineSpacingExtra,
            spaceWidthMultiplier = effectiveSpaceWidthMultiplier
        )
    }
    state.lineMetrics = metrics

    // Cursor blinking loop
    LaunchedEffect(state.cursorPosition, state.contentVersion, options.readOnly) {
        if (options.readOnly) {
            state.isCursorBlinkingOn = false
            return@LaunchedEffect
        }
        state.isCursorBlinkingOn = true
        while (true) {
            delay(500.milliseconds)
            state.isCursorBlinkingOn = !state.isCursorBlinkingOn
        }
    }

    LaunchedEffect(state.cursorPosition) {
        onCursorChange?.invoke(state.cursorPosition)
    }

    val density = LocalDensity.current
    val currentState by rememberUpdatedState(state)
    val currentMetrics by rememberUpdatedState(metrics)
    val currentRenderer by rememberUpdatedState(renderer)
    val currentDensity by rememberUpdatedState(density)
    val currentOptions by rememberUpdatedState(options)
    val currentTheme by rememberUpdatedState(theme)
    val currentLineSpacingMultiplier by rememberUpdatedState(effectiveLineSpacingMultiplier)
    val currentLineSpacingExtra by rememberUpdatedState(effectiveLineSpacingExtra)
    val currentSpaceWidthMultiplier by rememberUpdatedState(effectiveSpaceWidthMultiplier)

    val gutterWidth = renderer.calculateGutterWidth(
        lineCount = state.buffer.lineCount,
        metrics = metrics,
        density = density,
        showLineNumbers = options.lineNumbers,
        showFoldingGutter = options.codeFolding,
        hasGutterItems = state.gutterManager.items.isNotEmpty()
    )

    // Soft keyboard IME text field value
    var textFieldValue by remember(state) {
        mutableStateOf(
            TextFieldValue(
                text = state.buffer.getText(),
                selection = ComposeTextRange(state.buffer.positionToOffset(state.cursorPosition))
            )
        )
    }

    // Keep textFieldValue in sync when buffer changes externally (undo/redo, etc.)
    LaunchedEffect(state.contentVersion) {
        renderer.lineLayoutCache.clear()
        val currentBufText = state.buffer.getText()
        if (textFieldValue.text != currentBufText) {
            val offset = state.buffer.positionToOffset(state.cursorPosition)
            textFieldValue = TextFieldValue(
                text = currentBufText,
                selection = ComposeTextRange(offset, offset)
            )
        }
    }

    // Keep cursor selection in sync with external cursor changes
    LaunchedEffect(state.cursorPosition, state.selection) {
        val sel = state.selection.normalized
        val startOffset = state.buffer.positionToOffset(sel.start)
        val endOffset = state.buffer.positionToOffset(sel.end)
        val targetRange = ComposeTextRange(startOffset, endOffset)
        if (textFieldValue.selection != targetRange) {
            textFieldValue = textFieldValue.copy(
                selection = targetRange,
                composition = null
            )
        }
    }

    val initialMaxLineLen = remember(state.contentVersion) {
        var maxLen = 0
        val totalLines = state.buffer.lineCount
        val initialEnd = minOf(totalLines, 500)
        for (i in 0 until initialEnd) {
            val len = state.buffer.getLineLength(i)
            if (len > maxLen) maxLen = len
        }
        maxLen
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { size ->
                state.viewportWidth = size.width.toFloat()
                state.viewportHeight = size.height.toFloat()
            }
            .onKeyEvent { keyEvent ->
                KeyboardActionHandler.handleKeyEvent(keyEvent, state, options, clipboardManager)
            }
    ) {
        val densityPx = LocalDensity.current
        val wPx = with(densityPx) { maxWidth.toPx() }
        val hPx = with(densityPx) { maxHeight.toPx() }
        if (wPx > 0f && (state.viewportWidth == 0f || state.viewportWidth != wPx)) {
            state.viewportWidth = wPx
        }
        if (hPx > 0f && (state.viewportHeight == 0f || state.viewportHeight != hPx)) {
            state.viewportHeight = hPx
        }
        // Transparent BasicTextField to handle full Android IME interactions.
        // Kept 1dp and isolated from touch so it never intercepts canvas clicks.
        BasicTextField(
            value = textFieldValue,
            onValueChange = { newValue ->
                if (options.readOnly) return@BasicTextField

                val diff = computeTextFieldEditDiff(textFieldValue, newValue)
                if (diff != null) {
                    val startPos = state.buffer.offsetToPosition(diff.replaceStart)
                    val endPos = state.buffer.offsetToPosition(diff.replaceEnd)

                    if (diff.insertedText == "\n" || diff.insertedText == "\r\n") {
                        if (state.snippetSessionManager.isActive && state.snippetSessionManager.nextTabstop()) {
                            val fullText = state.buffer.getText()
                            val selNorm = state.selection.normalized
                            val sOff = state.buffer.positionToOffset(selNorm.start)
                            val eOff = state.buffer.positionToOffset(selNorm.end)
                            textFieldValue = TextFieldValue(
                                text = fullText,
                                selection = ComposeTextRange(sOff, eOff),
                                composition = null
                            )
                            state.scrollToCursor(gutterWidth, renderer)
                            return@BasicTextField
                        }
                        state.selection = TextRange(startPos, endPos)
                        state.cursorPosition = endPos
                        if (options.autoIndent) {
                            state.insertNewline(options.tabSize, options.useSpaces)
                        } else {
                            val newPos = state.buffer.replace(TextRange(startPos, endPos), "\n")
                            state.setCursor(newPos)
                        }
                        val fullText = state.buffer.getText()
                        val newCursorOffset =
                            state.buffer.positionToOffset(state.cursorPosition)
                        textFieldValue = TextFieldValue(
                            text = fullText,
                            selection = ComposeTextRange(newCursorOffset),
                            composition = null
                        )
                        state.scrollToCursor(gutterWidth, renderer)
                    } else if (options.autoCloseBrackets && diff.insertedText.length == 1) {
                        state.selection = TextRange(startPos, endPos)
                        state.cursorPosition = endPos
                        state.insertTextWithAutoClose(diff.insertedText, autoCloseBrackets = true)
                        val fullText = state.buffer.getText()
                        val selNorm = state.selection.normalized
                        val sOff = state.buffer.positionToOffset(selNorm.start)
                        val eOff = state.buffer.positionToOffset(selNorm.end)
                        textFieldValue = TextFieldValue(
                            text = fullText,
                            selection = ComposeTextRange(sOff, eOff),
                            composition = null
                        )
                        state.scrollToCursor(gutterWidth, renderer)
                    } else if (diff.insertedText.isEmpty() &&
                        textFieldValue.selection.collapsed &&
                        diff.replaceEnd - diff.replaceStart == 1 &&
                        newValue.selection.start < textFieldValue.selection.start &&
                        options.autoCloseBrackets &&
                        diff.replaceStart >= 0 &&
                        diff.replaceEnd < textFieldValue.text.length &&
                        org.cosmicide.core.editor.model.BracketMatcher.isEmptyPair(
                            textFieldValue.text[diff.replaceStart],
                            textFieldValue.text[diff.replaceEnd]
                        )
                    ) {
                        val closeEndPos = state.buffer.offsetToPosition(diff.replaceEnd + 1)
                        state.buffer.delete(TextRange(startPos, closeEndPos))
                        state.setCursor(startPos)
                        val fullText = state.buffer.getText()
                        val newCursorOffset = state.buffer.positionToOffset(state.cursorPosition)
                        textFieldValue = TextFieldValue(
                            text = fullText,
                            selection = ComposeTextRange(newCursorOffset),
                            composition = null
                        )
                        state.scrollToCursor(gutterWidth, renderer)
                    } else {
                        if (diff.insertedText.isEmpty()) {
                            state.buffer.delete(TextRange(startPos, endPos))
                        } else {
                            state.buffer.replace(TextRange(startPos, endPos), diff.insertedText)
                        }
                        val clampedCursor = newValue.selection.start.coerceIn(0, state.buffer.charCount)
                        val newCursorPos = state.buffer.offsetToPosition(clampedCursor)
                        state.setCursor(newCursorPos)
                        state.scrollToCursor(gutterWidth, renderer)
                        textFieldValue = newValue
                    }
                } else if (textFieldValue.selection != newValue.selection) {
                    val newCursorPos = state.buffer.offsetToPosition(newValue.selection.start)
                    val newSelEnd = state.buffer.offsetToPosition(newValue.selection.end)
                    state.selection = TextRange(newCursorPos, newSelEnd)
                    state.cursorPosition = newSelEnd
                    textFieldValue = newValue
                }
            },
            modifier = Modifier
                .size(1.dp)
                .alpha(0.01f)
                .focusRequester(textFieldFocusRequester),
            textStyle = activeTextStyle.copy(color = Color.Transparent),
            cursorBrush = SolidColor(Color.Transparent),
            keyboardOptions = KeyboardOptions(
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii
            ),
            decorationBox = { }
        )

        val performFling: (Offset) -> Unit = { velocity ->
            flingJob?.cancel()
            flingJob = coroutineScope.launch {
                val st = currentState
                val curMetrics = st.lineMetrics ?: currentMetrics
                // Forgiving multi-directional fling momentum:
                val strokeSpeed = velocity.getDistance()
                val absX = abs(velocity.x)
                val absY = abs(velocity.y)

                // If the swipe has any vertical component, preserve stroke momentum in the vertical direction
                val effectiveVy = if (absY >= absX * 0.35f) {
                    sign(velocity.y) * maxOf(absY, strokeSpeed * 0.90f)
                } else {
                    velocity.y
                }

                // Avoid diagonal drift unless user deliberately flung horizontally
                val effectiveVx = if (absX > absY * 0.9f && absX > 200f) {
                    sign(velocity.x) * maxOf(absX, strokeSpeed * 0.85f)
                } else if (absX > 150f && absY < absX * 1.5f) {
                    velocity.x * 0.5f
                } else {
                    0f
                }

                // Slightly softened velocity for a controlled, readable glide
                val speedFactor = 0.70f
                val flingVy = effectiveVy * speedFactor
                val flingVx = effectiveVx * speedFactor

                // Balanced friction decay: smooth and calm, avoiding runaway fast glides
                val decay = exponentialDecay<Float>(frictionMultiplier = 0.65f)
                var lastValueY = 0f
                var lastValueX = 0f

                val animY = launch {
                    if (abs(flingVy) > 25f) {
                        try {
                            Animatable(0f).animateDecay(
                                initialVelocity = -flingVy,
                                animationSpec = decay
                            ) {
                                val deltaY = value - lastValueY
                                lastValueY = value
                                val totalVLines = st.foldingModel.visualLineCount
                                val totalHeight = totalVLines * curMetrics.lineHeight
                                val overscroll = EditorGestureHandler.bottomOverscrollPx(st, currentDensity)
                                val maxScrollY =
                                    max(0f, totalHeight - st.viewportHeight + overscroll)
                                st.scrollY = (st.scrollY + deltaY).coerceIn(0f, maxScrollY)
                                if (st.scrollY <= 0f || st.scrollY >= maxScrollY) {
                                    throw CancellationException("Hit scroll boundary")
                                }
                            }
                        } catch (_: CancellationException) {
                        }
                    }
                }

                val animX = launch {
                    if (abs(flingVx) > 25f) {
                        try {
                            Animatable(0f).animateDecay(
                                initialVelocity = -flingVx,
                                animationSpec = decay
                            ) {
                                val deltaX = value - lastValueX
                                lastValueX = value
                                val overscroll = EditorGestureHandler.horizontalOverscrollPx(st, currentDensity)
                                val maxScrollX =
                                    max(0f, st.maxContentWidth - st.viewportWidth + overscroll)
                                st.scrollX = (st.scrollX + deltaX).coerceIn(0f, maxScrollX)
                                if (st.scrollX <= 0f || st.scrollX >= maxScrollX) {
                                    throw CancellationException("Hit scroll boundary")
                                }
                            }
                        } catch (_: CancellationException) {
                        }
                    }
                }

                animY.join()
                animX.join()
            }
        }

        // Main Virtualized Editor Canvas with Gestures
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(state) {
                    var pinchBaseFontSize = currentState.fontSize.value
                    var pinchBaseMetrics = currentState.lineMetrics ?: currentMetrics
                    var lastPinchCentroid = Offset.Zero

                    detectEditorGestures(
                        onDown = {
                            flingJob?.cancel()
                            flingJob = null
                        },
                        onTap = { offset ->
                            flingJob?.cancel()
                            val st = currentState
                            val curMetrics = st.lineMetrics ?: currentMetrics
                            val curGutter = currentRenderer.calculateGutterWidth(
                                lineCount = st.buffer.lineCount,
                                metrics = curMetrics,
                                density = currentDensity,
                                showLineNumbers = currentOptions.lineNumbers,
                                showFoldingGutter = currentOptions.codeFolding,
                                hasGutterItems = st.gutterManager.items.isNotEmpty()
                            )
                            val handled = EditorGestureHandler.handleTap(
                                offset = offset,
                                state = st,
                                metrics = curMetrics,
                                gutterWidth = curGutter,
                                renderer = currentRenderer,
                                density = currentDensity,
                                enableBreakpoints = currentOptions.enableBreakpoints
                            )
                            if (!handled) {
                                if (!currentOptions.readOnly) {
                                    textFieldFocusRequester.requestFocus()
                                    keyboardController?.show()
                                }
                                val charOffset = st.buffer.positionToOffset(st.cursorPosition)
                                textFieldValue = textFieldValue.copy(
                                    selection = ComposeTextRange(charOffset, charOffset),
                                    composition = null
                                )
                                st.scrollToCursor(curGutter, currentRenderer)
                            }
                        },
                        onDoubleTap = { offset ->
                            flingJob?.cancel()
                            if (!currentOptions.readOnly) {
                                textFieldFocusRequester.requestFocus()
                                keyboardController?.show()
                            }
                            val st = currentState
                            val curMetrics = st.lineMetrics ?: currentMetrics
                            val curGutter = currentRenderer.calculateGutterWidth(
                                lineCount = st.buffer.lineCount,
                                metrics = curMetrics,
                                density = currentDensity,
                                showLineNumbers = currentOptions.lineNumbers,
                                showFoldingGutter = currentOptions.codeFolding,
                                hasGutterItems = st.gutterManager.items.isNotEmpty()
                            )
                            EditorGestureHandler.handleDoubleTap(
                                offset,
                                st,
                                curMetrics,
                                curGutter,
                                currentRenderer,
                                currentDensity
                            )
                            st.completionManager.dismiss()
                            val sel = st.selection.normalized
                            val startOffset = st.buffer.positionToOffset(sel.start)
                            val endOffset = st.buffer.positionToOffset(sel.end)
                            textFieldValue = textFieldValue.copy(
                                selection = ComposeTextRange(startOffset, endOffset),
                                composition = null
                            )
                        },
                        onLongPress = { offset ->
                            flingJob?.cancel()
                            if (!currentOptions.readOnly) {
                                textFieldFocusRequester.requestFocus()
                            }
                            val st = currentState
                            val curMetrics = st.lineMetrics ?: currentMetrics
                            val curGutter = currentRenderer.calculateGutterWidth(
                                lineCount = st.buffer.lineCount,
                                metrics = curMetrics,
                                density = currentDensity,
                                showLineNumbers = currentOptions.lineNumbers,
                                showFoldingGutter = currentOptions.codeFolding,
                                hasGutterItems = st.gutterManager.items.isNotEmpty()
                            )
                            if (offset.x >= curGutter) {
                                val pos = EditorGestureHandler.offsetToPosition(
                                    offset,
                                    st,
                                    curMetrics,
                                    curGutter,
                                    currentRenderer,
                                    currentDensity
                                )
                                st.selectWordAt(pos)
                                st.completionManager.dismiss()
                                val sel = st.selection.normalized
                                val startOffset = st.buffer.positionToOffset(sel.start)
                                val endOffset = st.buffer.positionToOffset(sel.end)
                                textFieldValue = textFieldValue.copy(
                                    selection = ComposeTextRange(startOffset, endOffset),
                                    composition = null
                                )
                                onLongPress?.invoke(pos)
                            }
                        },
                        onPan = { panDelta ->
                            flingJob?.cancel()
                            val st = currentState
                            val curMetrics = st.lineMetrics ?: currentMetrics
                            EditorGestureHandler.handleScroll(
                                panDelta,
                                st,
                                curMetrics,
                                currentDensity
                            )
                        },
                        onFling = performFling,
                        onPinchStart = {
                            if (!currentOptions.pinchToZoom) return@detectEditorGestures
                            flingJob?.cancel()
                            flingJob = null
                            val st = currentState
                            pinchBaseFontSize = st.fontSize.value
                            pinchBaseMetrics = st.lineMetrics ?: currentMetrics
                            lastPinchCentroid = Offset(st.viewportWidth / 2f, st.viewportHeight / 2f)
                            pinchScale = 1f
                            isPinching = true
                        },
                        onPinchZoom = { zoomFactor, panDelta, centroid ->
                            if (!currentOptions.pinchToZoom) return@detectEditorGestures
                            flingJob?.cancel()
                            lastPinchCentroid = centroid
                            pinchScale = EditorGestureHandler.handlePinchTransform(
                                state = currentState,
                                baseFontSize = pinchBaseFontSize,
                                currentScale = pinchScale,
                                zoomFactor = zoomFactor,
                                panDelta = panDelta,
                                centroid = centroid,
                                metrics = pinchBaseMetrics,
                                density = currentDensity
                            )
                        },
                        onPinchEnd = {
                            if (!currentOptions.pinchToZoom) {
                                isPinching = false
                                pinchScale = 1f
                                return@detectEditorGestures
                            }
                            val finalScale = pinchScale
                            val st = currentState
                            if (abs(finalScale - 1f) > 0.001f) {
                                val committedFontSize =
                                    ((pinchBaseFontSize * finalScale).coerceIn(8f, 40f) * 10f).roundToInt() / 10f
                                val committedStyle = currentTheme.textStyle.copy(
                                    color = currentTheme.text,
                                    fontSize = committedFontSize.sp,
                                    fontFamily = st.fontFamily,
                                    fontFeatureSettings = if (currentOptions.useLigatures) null else "liga 0, calt 0",
                                )
                                val newMetrics = LineMetrics.measure(
                                    textMeasurer = textMeasurer,
                                    textStyle = committedStyle,
                                    lineSpacingMultiplier = currentLineSpacingMultiplier,
                                    lineSpacingExtra = currentLineSpacingExtra,
                                    spaceWidthMultiplier = currentSpaceWidthMultiplier
                                )
                                val oldGutter = currentRenderer.calculateGutterWidth(
                                    lineCount = st.buffer.lineCount,
                                    metrics = pinchBaseMetrics,
                                    density = currentDensity,
                                    showLineNumbers = currentOptions.lineNumbers,
                                    showFoldingGutter = currentOptions.codeFolding,
                                    hasGutterItems = st.gutterManager.items.isNotEmpty()
                                )
                                val newGutter = currentRenderer.calculateGutterWidth(
                                    lineCount = st.buffer.lineCount,
                                    metrics = newMetrics,
                                    density = currentDensity,
                                    showLineNumbers = currentOptions.lineNumbers,
                                    showFoldingGutter = currentOptions.codeFolding,
                                    hasGutterItems = st.gutterManager.items.isNotEmpty()
                                )
                                EditorGestureHandler.commitPinchZoom(
                                    state = st,
                                    pinchScale = finalScale,
                                    anchorCentroid = lastPinchCentroid,
                                    oldMetrics = pinchBaseMetrics,
                                    newMetrics = newMetrics,
                                    oldGutterWidth = oldGutter,
                                    newGutterWidth = newGutter,
                                    density = currentDensity
                                )
                                st.fontSize = committedFontSize.sp
                                st.lineMetrics = newMetrics
                            }
                            pinchScale = 1f
                            isPinching = false
                        }
                    )
                }
        ) {
            // Subscribe Canvas draw pass to reactive state changes
            val activeZoomScale = pinchScale
            state.contentVersion
            state.spanManager.version
            state.foldingModel.version
            state.scrollX
            state.scrollY
            state.isCursorBlinkingOn
            state.cursorPosition
            state.selection
            state.fontSize
            state.fontFamily
            state.spaceWidthMultiplier
            state.lineSpacingMultiplier
            state.lineSpacingExtra
            state.gutterManager.items
            state.inlayHintManager.version
            state.activeExecutionLine
            state.debugInlineValues

            // Calculate max line width for horizontal scrolling across initial, visible, and cursor lines
            var maxLen = initialMaxLineLen
            val totalLines = state.buffer.lineCount
            if (totalLines > 500) {
                val firstVis = (state.scrollY / metrics.lineHeight).toInt().coerceIn(0, totalLines - 1)
                val lastVis = ((state.scrollY + (state.viewportHeight / activeZoomScale)) / metrics.lineHeight).toInt()
                    .coerceIn(firstVis, totalLines - 1)
                for (v in firstVis..lastVis) {
                    val p = state.foldingModel.visualToPhysical(v)
                    if (p in 0 until totalLines) {
                        val len = state.buffer.getLineLength(p)
                        if (len > maxLen) maxLen = len
                    }
                }
                val curLine = state.cursorPosition.line
                if (curLine in 0 until totalLines) {
                    val len = state.buffer.getLineLength(curLine)
                    if (len > maxLen) maxLen = len
                }
            }
            val maxCharSpan = max(metrics.charWidth, metrics.spaceWidth)
            val textStartOffset = gutterWidth + 8.dp.toPx()
            val rightPadding = if (options.readOnly) 24.dp.toPx() else 100.dp.toPx()
            val computedWidth = textStartOffset + maxLen * maxCharSpan + rightPadding
            val targetMaxWidth = if (options.readOnly) {
                computedWidth
            } else {
                max(state.maxContentWidth, computedWidth)
            }
            if (state.maxContentWidth != targetMaxWidth) {
                state.maxContentWidth = targetMaxWidth
            }

            renderer.draw(
                drawScope = this,
                state = state,
                metrics = metrics,
                gutterWidth = gutterWidth,
                showLineNumbers = options.lineNumbers,
                showFoldingGutter = options.codeFolding,
                showIndentGuides = options.indentGuides,
                tabSize = options.tabSize,
                showBracketMatching = options.bracketMatching,
                showScrollbar = false,
                showNonPrintable = options.showNonPrintableCharacters,
                showCursor = !options.readOnly,
                highlightCurrentLine = options.highlightCurrentLine && !options.readOnly,
                relativeLineNumbers = options.relativeLineNumbers,
                printMarginColumn = options.printMarginColumn,
                zoomScale = activeZoomScale
            )
        }

        // Draggable Selection Handles (Expand / Collapse Selection Range like EditText)
        if (state.hasSelection && !isPinching) {
            val curMetrics = state.lineMetrics ?: metrics
            EditorSelectionHandles(
                state = state,
                theme = theme,
                metrics = curMetrics,
                gutterWidth = gutterWidth,
                renderer = renderer,
                onSelectionChanged = { updatedRange ->
                    state.completionManager.dismiss()
                    val sOffset = state.buffer.positionToOffset(updatedRange.normalized.start)
                    val eOffset = state.buffer.positionToOffset(updatedRange.normalized.end)
                    textFieldValue = textFieldValue.copy(
                        selection = ComposeTextRange(sOffset, eOffset),
                        composition = null
                    )
                },
                onDragStateChanged = { isDragging ->
                    isDraggingSelection = isDragging
                },
                onTapOutside = { clickPos ->
                    flingJob?.cancel()
                    if (!currentOptions.readOnly) {
                        textFieldFocusRequester.requestFocus()
                        keyboardController?.show()
                    }
                    val charOffset = state.buffer.positionToOffset(clickPos)
                    textFieldValue = textFieldValue.copy(
                        selection = ComposeTextRange(charOffset, charOffset),
                        composition = null
                    )
                    val curGutter = currentRenderer.calculateGutterWidth(
                        lineCount = state.buffer.lineCount,
                        metrics = curMetrics,
                        density = currentDensity,
                        showLineNumbers = currentOptions.lineNumbers,
                        showFoldingGutter = currentOptions.codeFolding,
                        hasGutterItems = state.gutterManager.items.isNotEmpty()
                    )
                    state.scrollToCursor(curGutter, currentRenderer)
                },
                onFling = performFling
            )
        }

        // Contextual Floating Selection Actions Menu (hidden while dragging selection or pinching)
        if (options.showSelectionMenu && state.hasSelection && !isDraggingSelection && !isPinching) {
            val sel = state.selection.normalized
            val curMetrics = state.lineMetrics ?: metrics
            val selVLine = state.foldingModel.physicalToVisual(sel.start.line)
            val selY = selVLine * curMetrics.lineHeight - state.scrollY
            val startLayout = renderer.getLineLayout(sel.start.line)
            val selLineLen = state.buffer.getLineLength(sel.start.line)
            val selCol = sel.start.column.coerceIn(0, selLineLen)
            val startOffset =
                if (startLayout != null && selCol in 0..startLayout.layoutInput.text.length) {
                    startLayout.getHorizontalPosition(selCol, usePrimaryDirection = true)
                } else {
                    selCol * curMetrics.charWidth
                }
            val textStartX = gutterWidth + with(density) { 8.dp.toPx() }
            val selX = textStartX + startOffset - state.scrollX

            SelectionActionBar(
                actions = effectiveSelectionActions,
                state = state,
                theme = theme,
                anchorX = selX,
                anchorY = selY,
                lineHeight = curMetrics.lineHeight,
                viewportWidth = state.viewportWidth,
                viewportHeight = state.viewportHeight
            )
        }

        // Interactive Fast Scroller
        if (options.showScrollbar && !isPinching) {
            EditorFastScroller(
                state = state,
                theme = theme,
                metrics = state.lineMetrics ?: metrics,
                onFastScrollStart = {
                    flingJob?.cancel()
                    flingJob = null
                }
            )
        }

        // Native Completion Suggestion Popup
        CompletionPopup(
            state = state,
            theme = theme,
            gutterWidth = gutterWidth
        )

        // Native Diagnostic Tooltip / Banner placed away from the active cursor line
        DiagnosticTooltipOverlay(
            state = state,
            theme = theme,
            metrics = state.lineMetrics ?: metrics,
        )
    }
}

@Composable
private fun BoxScope.DiagnosticTooltipOverlay(
    state: EditorState,
    theme: EditorTheme,
    metrics: LineMetrics,
) {
    if (state.diagnosticManager.activeDiagnostic == null) return

    val diagCursorInUpperHalf by remember(state, metrics) {
        derivedStateOf {
            val vLine = state.foldingModel.physicalToVisual(state.cursorPosition.line)
            val centerY = vLine * metrics.lineHeight - state.scrollY + (metrics.lineHeight / 2f)
            state.viewportHeight <= 0f || centerY < state.viewportHeight / 2f
        }
    }

    DiagnosticTooltip(
        state = state,
        theme = theme,
        modifier = Modifier
            .align(if (diagCursorInUpperHalf) Alignment.BottomEnd else Alignment.TopEnd)
            .padding(
                top = if (diagCursorInUpperHalf) 0.dp else 8.dp,
                bottom = if (diagCursorInUpperHalf) 8.dp else 0.dp,
                end = 8.dp
            )
    )
}
