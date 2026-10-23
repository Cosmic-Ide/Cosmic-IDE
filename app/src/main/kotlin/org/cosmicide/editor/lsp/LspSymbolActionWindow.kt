package org.cosmicide.editor.lsp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ComposeViewContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import io.github.rosemoe.sora.event.LongPressEvent
import io.github.rosemoe.sora.event.ScrollEvent
import io.github.rosemoe.sora.lsp.editor.LspEditor
import io.github.rosemoe.sora.lsp.events.EventType
import io.github.rosemoe.sora.lsp.events.workspace.workSpaceApplyEdit
import io.github.rosemoe.sora.lsp.events.workspace.workSpaceExecuteCommand
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.base.EditorPopupWindow
import io.github.rosemoe.sora.widget.subscribeAlways
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.cosmicide.editor.navigation.EditorNavigationCoordinator
import org.cosmicide.editor.navigation.NavigationTarget
import org.eclipse.lsp4j.ApplyWorkspaceEditParams
import org.eclipse.lsp4j.CodeAction
import org.eclipse.lsp4j.Command
import org.eclipse.lsp4j.ExecuteCommandParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.jsonrpc.messages.Either
import kotlin.time.Duration.Companion.seconds
import android.graphics.Color as AndroidColor

class LspSymbolActionWindow(
    private val codeEditor: CodeEditor,
    private val lspEditor: LspEditor,
    private val colorScheme: ColorScheme
) : EditorPopupWindow(
    codeEditor,
    FEATURE_SHOW_OUTSIDE_VIEW_ALLOWED
) {

    private lateinit var composeView: ComposeView
    private var uiState by mutableStateOf(SymbolDetailsState())
    private var currentLine = 0
    private var currentColumn = 0
    private var loadJob: Job? = null

    private val scrollSubscription = codeEditor.subscribeAlways<ScrollEvent> { event ->
        // Only user-driven scrolling should close the card. Layout changes (for example the IME
        // hiding) also emit ScrollEvent(CAUSE_MAKE_POSITION_VISIBLE), which previously dismissed
        // the card immediately after it opened.
        if (isShowing && event.isUserScroll()) {
            dismiss()
        }
    }

    init {
        // Keep the editor focused so the soft keyboard stays visible while the card is open.
        // Focus is only taken temporarily while the rename field needs text input.
        popup.isFocusable = false
        popup.isOutsideTouchable = true
        popup.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
        parentView.setBackgroundColor(AndroidColor.TRANSPARENT)
        val inflater = LayoutInflater.from(codeEditor.context)
        val view = createView(inflater)
        setContentView(view)
    }

    private fun createView(inflater: LayoutInflater): View {
        composeView = ComposeView(inflater.context).apply {
            setViewTreeLifecycleOwner(codeEditor.findViewTreeLifecycleOwner())
            setViewTreeViewModelStoreOwner(codeEditor.findViewTreeViewModelStoreOwner())
            setViewTreeSavedStateRegistryOwner(codeEditor.findViewTreeSavedStateRegistryOwner())
            setBackgroundColor(AndroidColor.TRANSPARENT)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                MaterialTheme(colorScheme = colorScheme) {
                    SymbolActionCard(
                        state = uiState,
                        onTargetClick = ::navigateToTarget,
                        onCodeActionClick = ::executeCodeAction,
                        onStartRename = ::startRename,
                        onCancelRename = ::cancelRename,
                        onRenameConfirm = ::executeRename,
                        onDismiss = ::dismiss,
                        onSelectWord = {
                            dismiss()
                            codeEditor.selectWord(currentLine, currentColumn)
                        },
                        onCopySymbol = ::copySymbolNameToClipboard,
                        onContentChanged = ::resizeWindow
                    )
                }
            }

            if (codeEditor.isAttachedToWindow) {
                createComposition(ComposeViewContext(codeEditor))
            }
        }
        return composeView
    }

    fun onLongPress(event: LongPressEvent): Boolean {
        if (!lspEditor.isConnected) return false
        val caps = lspEditor.requestManager.capabilities
        if (!caps.hasAnySymbolAction()) return false

        val line = event.line
        val column = event.column
        val symbol = codeEditor.text.getIdentifierAt(line, column) ?: return false
        currentLine = line
        currentColumn = column

        showAt(line, column, symbol)
        return true
    }

    fun showAt(line: Int, column: Int, symbolName: String) {
        currentLine = line
        currentColumn = column
        loadDirectly(line, column, symbolName)
        resizeWindow()
        show()
    }

    override fun dismiss() {
        loadJob?.cancel()
        loadJob = null
        if (popup.isFocusable) {
            popup.isFocusable = false
            popup.update()
            codeEditor.post { codeEditor.requestFocus() }
        }
        super.dismiss()
    }

    private fun startRename() {
        popup.isFocusable = true
        popup.update()
        uiState = uiState.copy(isRenaming = true)
    }

    private fun cancelRename() {
        uiState = uiState.copy(isRenaming = false)
        popup.isFocusable = false
        popup.update()
        codeEditor.post { codeEditor.requestFocus() }
    }

    private fun loadDirectly(line: Int, column: Int, symbolName: String) {
        val caps = lspEditor.requestManager.capabilities
        val range = codeEditor.text.getIdentifierRangeAt(line, column)
            ?: Range(Position(line, column), Position(line, column))

        uiState = SymbolDetailsState(
            symbolName = symbolName,
            isLoading = true,
            canRename = caps.supportsRename()
        )

        loadJob?.cancel()
        loadJob = lspEditor.coroutineScope.launch {
            val defDeferred = async(Dispatchers.IO) {
                if (caps.supportsDefinition()) LspNavigationService.queryDefinitions(lspEditor, line, column)
                else emptyList()
            }
            val declDeferred = async(Dispatchers.IO) {
                if (caps.supportsDeclaration()) LspNavigationService.queryDeclarations(lspEditor, line, column)
                else emptyList()
            }
            val implDeferred = async(Dispatchers.IO) {
                if (caps.supportsImplementation()) LspNavigationService.queryImplementations(lspEditor, line, column)
                else emptyList()
            }
            val typeDefDeferred = async(Dispatchers.IO) {
                if (caps.supportsTypeDefinition()) LspNavigationService.queryTypeDefinitions(lspEditor, line, column)
                else emptyList()
            }
            val refDeferred = async(Dispatchers.IO) {
                if (caps.supportsReferences()) LspNavigationService.queryReferences(lspEditor, line, column)
                else emptyList()
            }
            val caDeferred = async(Dispatchers.IO) {
                if (caps.supportsCodeAction()) LspNavigationService.queryCodeActions(lspEditor, range)
                else emptyList()
            }
            val hoverDeferred = async(Dispatchers.IO) {
                if (caps.supportsHover()) LspNavigationService.queryHover(lspEditor, line, column)
                else null
            }

            val defs = defDeferred.await()
            val decls = declDeferred.await()
            val impls = implDeferred.await()
            val typeDefs = typeDefDeferred.await()
            val refs = refDeferred.await()
            val cas = caDeferred.await()
            val hover = hoverDeferred.await()

            // Filter out declarations that are identical to definitions
            val distinctDecls = decls.filterNot { d ->
                defs.any { it.uri == d.uri && it.range.start.line == d.range.start.line }
            }

            withContext(Dispatchers.Main) {
                uiState = uiState.copy(
                    isLoading = false,
                    hoverDoc = hover,
                    definitions = defs,
                    declarations = distinctDecls,
                    implementations = impls,
                    typeDefinitions = typeDefs,
                    references = refs,
                    codeActions = cas
                )
            }
        }
    }

    private fun navigateToTarget(target: LspNavTarget) {
        dismiss()
        val file = target.file ?: LspNavigationService.uriToFile(target.uri) ?: return
        EditorNavigationCoordinator.navigate(
            NavigationTarget(
                file = file,
                startLine = target.range.start.line,
                startColumn = target.range.start.character,
                endLine = target.range.end.line,
                endColumn = target.range.end.character
            )
        )
    }

    private fun executeCodeAction(action: Either<Command, CodeAction>) {
        dismiss()
        if (action.isRight) {
            val codeAction = action.right
            codeAction.edit?.let { edit ->
                lspEditor.eventManager.emit(EventType.workSpaceApplyEdit, ApplyWorkspaceEditParams(edit))
            }
            codeAction.command?.let { command ->
                executeCommand(command)
            }
        } else {
            executeCommand(action.left)
        }
    }

    private fun executeCommand(command: Command) {
        lspEditor.coroutineScope.launch {
            lspEditor.eventManager.emitAsync(EventType.workSpaceExecuteCommand) {
                ExecuteCommandParams(command.command, command.arguments)
            }
        }
    }

    private fun executeRename(newName: String) {
        uiState = uiState.copy(isApplyingRename = true)
        lspEditor.coroutineScope.launch {
            val edit = LspNavigationService.queryRename(lspEditor, currentLine, currentColumn, newName)
            withContext(Dispatchers.Main) {
                dismiss()
                if (edit != null) {
                    lspEditor.eventManager.emit(EventType.workSpaceApplyEdit, ApplyWorkspaceEditParams(edit))
                }
            }
        }
    }

    private fun copySymbolNameToClipboard() {
        val sym = uiState.symbolName
        if (sym.isBlank()) return
        val clipboard = codeEditor.context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Symbol", sym))
    }

    private fun resizeWindow() {
        if (!::composeView.isInitialized) return
        composeView.requestLayout()
        composeView.post {
            if (!::composeView.isInitialized) return@post
            val maxWidth = (codeEditor.width * 0.94f).toInt().coerceAtLeast(1)
            val availableHeight = (codeEditor.height * 0.70f).toInt()
            val maxHeight = minOf(dp(440), availableHeight.coerceAtLeast(dp(200)))
            val (w, h) = measureContent(maxWidth, maxHeight)
            setSize(w, h)
            updateWindowPosition(currentLine, currentColumn)
        }
    }

    private fun measureContent(maxWidth: Int, maxHeight: Int): Pair<Int, Int> {
        composeView.measure(
            View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST)
        )
        return composeView.measuredWidth.coerceAtMost(maxWidth) to
                composeView.measuredHeight.coerceAtMost(maxHeight)
    }

    private fun updateWindowPosition(line: Int, column: Int) {
        val charX = codeEditor.getCharOffsetX(line, column)
        val charY = codeEditor.getCharOffsetY(line, column)
        val padding = dp(16)
        val margin = dp(10)
        val anchor = charY - codeEditor.rowHeight - margin
        val maxY = (codeEditor.height - height - padding).coerceAtLeast(padding)
        val aboveTop = anchor - height
        val belowTop = (charY + codeEditor.rowHeight * 1.5f).toInt()
        val windowY = if (aboveTop >= padding) {
            aboveTop.toInt().coerceIn(padding, maxY)
        } else {
            belowTop.coerceIn(padding, maxY)
        }
        val maxX = (codeEditor.width - width - padding).coerceAtLeast(padding)
        val windowX = (charX - width / 2f).toInt().coerceIn(padding, maxX)
        setLocationAbsolutely(windowX, windowY)
    }

    override fun unregister() {
        scrollSubscription.unsubscribe()
        super.unregister()
    }

    private fun dp(value: Int): Int = (codeEditor.dpUnit * value).toInt()
}

private fun ScrollEvent.isUserScroll(): Boolean {
    return cause == ScrollEvent.CAUSE_USER_DRAG || cause == ScrollEvent.CAUSE_USER_FLING
}

data class SymbolDetailsState(
    val symbolName: String = "",
    val isLoading: Boolean = false,
    val hoverDoc: String? = null,
    val definitions: List<LspNavTarget> = emptyList(),
    val declarations: List<LspNavTarget> = emptyList(),
    val implementations: List<LspNavTarget> = emptyList(),
    val typeDefinitions: List<LspNavTarget> = emptyList(),
    val references: List<LspNavTarget> = emptyList(),
    val codeActions: List<Either<Command, CodeAction>> = emptyList(),
    val canRename: Boolean = false,
    val isRenaming: Boolean = false,
    val isApplyingRename: Boolean = false
) {
    val isEmpty: Boolean
        get() = !isLoading && hoverDoc.isNullOrBlank() && definitions.isEmpty() &&
                declarations.isEmpty() && implementations.isEmpty() &&
                typeDefinitions.isEmpty() && references.isEmpty() && codeActions.isEmpty() && !canRename
}

@Composable
private fun SymbolActionCard(
    state: SymbolDetailsState,
    onTargetClick: (LspNavTarget) -> Unit,
    onCodeActionClick: (Either<Command, CodeAction>) -> Unit,
    onStartRename: () -> Unit,
    onCancelRename: () -> Unit,
    onRenameConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    onSelectWord: () -> Unit,
    onCopySymbol: () -> Unit,
    onContentChanged: () -> Unit
) {
    val scrollState = rememberScrollState()
    var copied by remember { mutableStateOf(false) }
    var showAllReferences by remember { mutableStateOf(false) }

    // The popup itself is not focusable (so the editor keeps the IME), which means it does not
    // receive back presses. Handle back here while the card is composed.
    BackHandler {
        if (state.isRenaming) onCancelRename() else onDismiss()
    }

    LaunchedEffect(state) {
        onContentChanged()
    }
    LaunchedEffect(copied) {
        if (copied) {
            kotlinx.coroutines.delay(1.5.seconds)
            copied = false
        }
    }

    Surface(
        modifier = Modifier.widthIn(min = 280.dp, max = 520.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f)),
        tonalElevation = 5.dp,
        shadowElevation = 10.dp
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 440.dp)
                .fillMaxWidth()
        ) {
            // Header Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    modifier = Modifier.size(26.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.primary
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Code,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))

                Text(
                    text = state.symbolName,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (state.isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(6.dp))
                }

                if (state.canRename && !state.isRenaming) {
                    IconButton(
                        onClick = onStartRename,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Edit,
                            contentDescription = "Rename symbol",
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                IconButton(
                    onClick = {
                        onCopySymbol()
                        copied = true
                    },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                        contentDescription = "Copy symbol name",
                        modifier = Modifier.size(15.dp)
                    )
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Close",
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            // Body Area (Scrollable List with loaded options)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(scrollState)
            ) {
                if (state.isRenaming) {
                    RenameSection(
                        currentName = state.symbolName,
                        isApplying = state.isApplyingRename,
                        onCancel = onCancelRename,
                        onConfirm = onRenameConfirm
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    ) {
                        // 1. Documentation / Hover Info (if available)
                        if (!state.hoverDoc.isNullOrBlank()) {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp)
                                ) {
                                    val codeFontFamily = remember { FontFamily.Monospace }
                                    Markdown(
                                        content = state.hoverDoc,
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = markdownColor(
                                            text = MaterialTheme.colorScheme.onSurface,
                                            codeBackground = MaterialTheme.colorScheme.surfaceContainerHighest,
                                            inlineCodeBackground = MaterialTheme.colorScheme.surfaceContainerHighest,
                                            dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                            tableBackground = MaterialTheme.colorScheme.surfaceContainerLow
                                        ),
                                        components = lspMarkdownComponents(codeFontFamily),
                                        typography = markdownTypography(
                                            text = MaterialTheme.typography.bodySmall,
                                            code = MaterialTheme.typography.bodySmall.copy(fontFamily = codeFontFamily),
                                            inlineCode = MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = codeFontFamily,
                                                fontSize = TextUnit.Unspecified
                                            ),
                                            paragraph = MaterialTheme.typography.bodySmall
                                        )
                                    )
                                }
                            }
                        }

                        // 2. Definitions
                        if (state.definitions.isNotEmpty()) {
                            SectionHeader(
                                title = "Definitions",
                                count = state.definitions.size,
                                icon = Icons.Rounded.Code
                            )
                            state.definitions.forEach { target ->
                                TargetLocationRow(
                                    target = target,
                                    onClick = { onTargetClick(target) }
                                )
                            }
                        }

                        // 3. Declarations (distinct from definitions)
                        if (state.declarations.isNotEmpty()) {
                            SectionHeader(
                                title = "Declarations",
                                count = state.declarations.size,
                                icon = Icons.Filled.Description
                            )
                            state.declarations.forEach { target ->
                                TargetLocationRow(
                                    target = target,
                                    onClick = { onTargetClick(target) }
                                )
                            }
                        }

                        // 4. Implementations
                        if (state.implementations.isNotEmpty()) {
                            SectionHeader(
                                title = "Implementations",
                                count = state.implementations.size,
                                icon = Icons.Filled.Hub
                            )
                            state.implementations.forEach { target ->
                                TargetLocationRow(
                                    target = target,
                                    onClick = { onTargetClick(target) }
                                )
                            }
                        }

                        // 5. Type Definitions
                        if (state.typeDefinitions.isNotEmpty()) {
                            SectionHeader(
                                title = "Type Definitions",
                                count = state.typeDefinitions.size,
                                icon = Icons.Rounded.Search
                            )
                            state.typeDefinitions.forEach { target ->
                                TargetLocationRow(
                                    target = target,
                                    onClick = { onTargetClick(target) }
                                )
                            }
                        }

                        // 6. References
                        if (state.references.isNotEmpty()) {
                            SectionHeader(
                                title = "References",
                                count = state.references.size,
                                icon = Icons.Filled.Hub
                            )
                            val displayRefs = if (showAllReferences || state.references.size <= 15) {
                                state.references
                            } else {
                                state.references.take(15)
                            }
                            displayRefs.forEach { target ->
                                TargetLocationRow(
                                    target = target,
                                    onClick = { onTargetClick(target) }
                                )
                            }
                            if (!showAllReferences && state.references.size > 15) {
                                TextButton(
                                    onClick = { showAllReferences = true },
                                    modifier = Modifier.padding(horizontal = 14.dp)
                                ) {
                                    Text("Show all ${state.references.size} references")
                                }
                            }
                        }

                        // 7. Refactorings & Code Actions
                        if (state.codeActions.isNotEmpty()) {
                            SectionHeader(
                                title = "Refactorings & Fixes",
                                count = state.codeActions.size,
                                icon = Icons.Rounded.AutoFixHigh
                            )
                            state.codeActions.forEach { either ->
                                val title = if (either.isRight) either.right.title else either.left.title
                                val isPreferred = either.isRight && either.right.isPreferred == true
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onCodeActionClick(either) }
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoFixHigh,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = if (isPreferred) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isPreferred) FontWeight.SemiBold else FontWeight.Normal,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        // 8. Rename option in list (if supported)
                        if (state.canRename) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(onClick = onStartRename)
                                    .padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Edit,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = "Rename '${state.symbolName}'...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        // If empty and not loading
                        if (state.isEmpty) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Info,
                                    contentDescription = null,
                                    modifier = Modifier.size(24.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = "No LSP actions or locations found for '${state.symbolName}'",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 4.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                        )

                        // 9. Select Word Option
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onSelectWord)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SelectAll,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = "Select Word",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    count: Int? = null,
    icon: ImageVector
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (count != null && count > 1) "$title ($count)" else title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            letterSpacing = 0.5.sp
        )
    }
}

@Composable
private fun RenameSection(
    currentName: String,
    isApplying: Boolean,
    onCancel: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var newName by remember(currentName) { mutableStateOf(currentName) }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // The popup is made focusable by the window before this section is composed. Waiting a
        // frame lets the window flag update land before the field asks for focus/IME.
        withFrameNanos { }
        runCatching { focusRequester.requestFocus() }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
    ) {
        Text(
            text = "Rename Symbol",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = newName,
            onValueChange = { newName = it },
            label = { Text("New identifier name") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester),
            enabled = !isApplying
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isApplying) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
            }
            OutlinedButton(onClick = onCancel, enabled = !isApplying) {
                Text("Cancel")
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { onConfirm(newName.trim()) },
                enabled = !isApplying && newName.isNotBlank() && newName != currentName
            ) {
                Text("Rename")
            }
        }
    }
}

@Composable
private fun TargetLocationRow(
    target: LspNavTarget,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = target.fileName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                ) {
                    Text(
                        text = "L${target.lineNumber}:${target.columnNumber}",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (!target.previewText.isNullOrBlank()) {
                Spacer(Modifier.height(3.dp))
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = target.previewText,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }
            }
        }

        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        )
    }
}
