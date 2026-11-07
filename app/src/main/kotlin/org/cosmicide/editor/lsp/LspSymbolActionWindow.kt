package org.cosmicide.editor.lsp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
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
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.window.Dialog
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
import org.eclipse.lsp4j.CallHierarchyIncomingCall
import org.eclipse.lsp4j.CallHierarchyOutgoingCall
import org.eclipse.lsp4j.CodeAction
import org.eclipse.lsp4j.CodeLens
import org.eclipse.lsp4j.ColorInformation
import org.eclipse.lsp4j.ColorPresentation
import org.eclipse.lsp4j.Command
import org.eclipse.lsp4j.DocumentLink
import org.eclipse.lsp4j.ExecuteCommandParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.TypeHierarchyItem
import org.eclipse.lsp4j.jsonrpc.messages.Either
import kotlin.math.roundToInt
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
    private var transientWindowsSuppressed = false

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
                        onFormatDocument = {
                            dismiss()
                            codeEditor.formatCodeAsync()
                        },
                        onSmartExpand = {
                            dismiss()
                            lspEditor.coroutineScope.launch {
                                codeEditor.selectionRangeCoordinator?.expandSelection()
                            }
                        },
                        onOpenLink = { link ->
                            dismiss()
                            codeEditor.documentLinkCoordinator?.openLink(
                                codeEditor.context,
                                link,
                                lspEditor.coroutineScope
                            )
                        },
                        onApplyColorPresentation = { colorInfo, presentation ->
                            dismiss()
                            codeEditor.documentColorCoordinator?.applyColorPresentation(
                                colorInfo,
                                presentation
                            )
                        },
                        onCodeLensClick = { lens ->
                            dismiss()
                            codeEditor.codeLensCoordinator?.executeLens(lens)
                        },
                        onToggleFold = {
                            dismiss()
                            codeEditor.foldingRangeCoordinator?.toggleFold(currentLine)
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
        suppressTransientWindows()
        loadDirectly(line, column, symbolName)
        resizeWindow()
        show()
    }

    /**
     * Hover ("symbol info") and signature help are anchored near the caret and would overlap the
     * symbol card. Sora reuses the same window instances for later requests, so they must be
     * disabled, not just dismissed, for as long as the card is open.
     */
    private fun suppressTransientWindows() {
        transientWindowsSuppressed = true
        lspEditor.signatureHelpWindow?.let { window ->
            window.dismiss()
            window.setEnabled(false)
        }
        lspEditor.hoverWindow?.let { window ->
            window.dismiss()
            window.setEnabled(false)
        }
    }

    private fun restoreTransientWindows() {
        if (!transientWindowsSuppressed) return
        transientWindowsSuppressed = false
        lspEditor.signatureHelpWindow?.setEnabled(true)
        lspEditor.hoverWindow?.setEnabled(true)
    }

    override fun dismiss() {
        loadJob?.cancel()
        loadJob = null
        restoreTransientWindows()
        if (popup.isFocusable) {
            popup.isFocusable = false
            popup.update()
            codeEditor.post { codeEditor.requestFocus() }
        }
        super.dismiss()
    }

    private fun startRename() {
        val caps = lspEditor.requestManager.capabilities
        if (caps.supportsPrepareRename()) {
            lspEditor.coroutineScope.launch {
                val prepareResult =
                    LspNavigationService.queryPrepareRename(lspEditor, currentLine, currentColumn)
                withContext(Dispatchers.Main) {
                    if (prepareResult != null) {
                        val initialName = when {
                            prepareResult.isFirst -> {
                                val range = prepareResult.first
                                val lineText = codeEditor.text.getLineString(range.start.line)
                                if (range.start.line == range.end.line && range.end.character <= lineText.length) {
                                    lineText.substring(range.start.character, range.end.character)
                                } else uiState.symbolName
                            }

                            prepareResult.isSecond -> {
                                prepareResult.second.placeholder ?: uiState.symbolName
                            }

                            else -> uiState.symbolName
                        }
                        uiState = uiState.copy(isRenaming = true, symbolName = initialName)
                    } else {
                        android.widget.Toast.makeText(
                            codeEditor.context,
                            "Cannot rename this symbol",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        } else {
            uiState = uiState.copy(isRenaming = true)
        }
    }

    private fun cancelRename() {
        uiState = uiState.copy(isRenaming = false)
        codeEditor.post { codeEditor.requestFocus() }
    }

    private fun loadDirectly(line: Int, column: Int, symbolName: String) {
        val caps = lspEditor.requestManager.capabilities
        val range = codeEditor.text.getIdentifierRangeAt(line, column)
            ?: Range(Position(line, column), Position(line, column))

        uiState = SymbolDetailsState(
            symbolName = symbolName,
            isLoading = true,
            canRename = caps.supportsRename(),
            canFormat = caps.supportsFormatting() || caps.supportsRangeFormatting(),
            canSmartExpand = caps.supportsSelectionRange()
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
            val callHierarchyDeferred = async(Dispatchers.IO) {
                if (caps.supportsCallHierarchy()) {
                    val items = LspNavigationService.prepareCallHierarchy(lspEditor, line, column)
                    val incoming = mutableListOf<CallHierarchyIncomingCall>()
                    val outgoing = mutableListOf<CallHierarchyOutgoingCall>()
                    for (item in items) {
                        incoming.addAll(LspNavigationService.queryIncomingCalls(lspEditor, item))
                        outgoing.addAll(LspNavigationService.queryOutgoingCalls(lspEditor, item))
                    }
                    Pair(incoming, outgoing)
                } else Pair(emptyList<CallHierarchyIncomingCall>(), emptyList<CallHierarchyOutgoingCall>())
            }
            val typeHierarchyDeferred = async(Dispatchers.IO) {
                if (caps.supportsTypeHierarchy()) {
                    val items = LspNavigationService.prepareTypeHierarchy(lspEditor, line, column)
                    val supertypes = mutableListOf<TypeHierarchyItem>()
                    val subtypes = mutableListOf<TypeHierarchyItem>()
                    for (item in items) {
                        supertypes.addAll(LspNavigationService.querySupertypes(lspEditor, item))
                        subtypes.addAll(LspNavigationService.querySubtypes(lspEditor, item))
                    }
                    Pair(supertypes, subtypes)
                } else Pair(emptyList<TypeHierarchyItem>(), emptyList<TypeHierarchyItem>())
            }
            val linksDeferred = async(Dispatchers.IO) {
                if (caps.supportsDocumentLink()) {
                    val allLinks = LspNavigationService.queryDocumentLinks(lspEditor)
                    allLinks.filter {
                        LspDocumentLinkCoordinator.isPositionInRange(
                            line,
                            column,
                            it.range
                        )
                    }
                } else emptyList()
            }
            val colorDeferred = async(Dispatchers.IO) {
                if (caps.supportsDocumentColor()) {
                    val allColors = LspNavigationService.queryDocumentColors(lspEditor)
                    val match = allColors.firstOrNull {
                        LspDocumentColorCoordinator.isPositionInRange(
                            line,
                            column,
                            it.range
                        )
                    }
                    if (match != null) {
                        val presentations = LspNavigationService.queryColorPresentations(
                            lspEditor,
                            match.color,
                            match.range
                        )
                        Pair(match, presentations)
                    } else null
                } else null
            }
            val codeLensDeferred = async(Dispatchers.IO) {
                if (caps.supportsCodeLens()) {
                    val allLenses = codeEditor.codeLensCoordinator?.getCodeLenses()
                        ?: LspNavigationService.queryCodeLenses(lspEditor)
                    allLenses.filter { line in it.range.start.line..it.range.end.line }
                } else emptyList()
            }

            val defs = defDeferred.await()
            val decls = declDeferred.await()
            val impls = implDeferred.await()
            val typeDefs = typeDefDeferred.await()
            val refs = refDeferred.await()
            val cas = caDeferred.await()
            val hover = hoverDeferred.await()
            val (incoming, outgoing) = callHierarchyDeferred.await()
            val (supertypes, subtypes) = typeHierarchyDeferred.await()
            val links = linksDeferred.await()
            val colorMatch = colorDeferred.await()
            val lenses = codeLensDeferred.await()
            val isFolded = codeEditor.foldingRangeCoordinator?.isLineFolded(line) == true
            val canFold =
                isFolded || (codeEditor.foldingRangeCoordinator?.getFoldingRangeAt(line) != null)

            // Servers often answer definition, declaration, type definition and implementation
            // with the same destination. Keep the most specific section (definition first) and
            // drop rows that would navigate to a location already listed above.
            val claimedLocations = mutableSetOf<String>()
            fun unique(targets: List<LspNavTarget>) =
                targets.filter { claimedLocations.add(it.locationKey) }

            val distinctDefs = unique(defs)
            val distinctDecls = unique(decls)
            val distinctImpls = unique(impls)
            val distinctTypeDefs = unique(typeDefs)
            val distinctRefs = unique(refs)

            withContext(Dispatchers.Main) {
                uiState = uiState.copy(
                    isLoading = false,
                    hoverDoc = hover,
                    definitions = distinctDefs,
                    declarations = distinctDecls,
                    implementations = distinctImpls,
                    typeDefinitions = distinctTypeDefs,
                    references = distinctRefs,
                    incomingCalls = incoming,
                    outgoingCalls = outgoing,
                    supertypes = supertypes,
                    subtypes = subtypes,
                    documentLinks = links,
                    colorInfo = colorMatch?.first,
                    colorPresentations = colorMatch?.second.orEmpty(),
                    codeLenses = lenses,
                    codeActions = cas,
                    canRename = caps.supportsRename(),
                    canFormat = caps.supportsFormatting() || caps.supportsRangeFormatting(),
                    canSmartExpand = caps.supportsSelectionRange(),
                    isFolded = isFolded,
                    canFold = canFold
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
            val maxHeight = minOf(dp(460), availableHeight.coerceAtLeast(dp(200)))
            val (w, h) = measureContent(maxWidth, maxHeight)
            val currentWidth = width
            val currentHeight = height
            setSize(w, h)
            // Avoid repositioning on size changes caused by IME/keyboard transitions. Only
            // reposition if we have not yet placed the window.
            if (currentWidth <= 0 || currentHeight <= 0) {
                updateWindowPosition(currentLine, currentColumn)
            } else {
                // Keep anchored in place; if height grew/shrank, clamp to viewport.
                val padding = dp(16)
                val maxY = (codeEditor.height - h - padding).coerceAtLeast(padding)
                val maxX = (codeEditor.width - w - padding).coerceAtLeast(padding)
                try {
                    val xField = this::class.java.superclass?.getDeclaredField("x")
                        ?: throw NoSuchFieldException()
                    val yField = this::class.java.superclass?.getDeclaredField("y")
                        ?: throw NoSuchFieldException()
                    xField.isAccessible = true
                    yField.isAccessible = true
                    val cx = (xField.get(this) as? Number)?.toInt() ?: return@post
                    val cy = (yField.get(this) as? Number)?.toInt() ?: return@post
                    if (cx < 0 || cy < 0) {
                        updateWindowPosition(currentLine, currentColumn)
                    } else {
                        val nx = cx.coerceIn(padding, maxX)
                        val ny = cy.coerceIn(padding, maxY)
                        if (nx != cx || ny != cy) {
                            setLocationAbsolutely(nx, ny)
                        }
                    }
                } catch (_: Throwable) {
                    // Best effort only.
                }
            }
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
        restoreTransientWindows()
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
    val incomingCalls: List<CallHierarchyIncomingCall> = emptyList(),
    val outgoingCalls: List<CallHierarchyOutgoingCall> = emptyList(),
    val supertypes: List<TypeHierarchyItem> = emptyList(),
    val subtypes: List<TypeHierarchyItem> = emptyList(),
    val documentLinks: List<DocumentLink> = emptyList(),
    val colorInfo: ColorInformation? = null,
    val colorPresentations: List<ColorPresentation> = emptyList(),
    val codeLenses: List<CodeLens> = emptyList(),
    val codeActions: List<Either<Command, CodeAction>> = emptyList(),
    val canRename: Boolean = false,
    val canFormat: Boolean = false,
    val canSmartExpand: Boolean = false,
    val isFolded: Boolean = false,
    val canFold: Boolean = false,
    val isRenaming: Boolean = false,
    val isApplyingRename: Boolean = false
) {
    val isEmpty: Boolean
        get() = !isLoading && hoverDoc.isNullOrBlank() && definitions.isEmpty() &&
                declarations.isEmpty() && implementations.isEmpty() &&
                typeDefinitions.isEmpty() && references.isEmpty() &&
                incomingCalls.isEmpty() && outgoingCalls.isEmpty() &&
                supertypes.isEmpty() && subtypes.isEmpty() &&
                documentLinks.isEmpty() && colorInfo == null &&
                codeLenses.isEmpty() && codeActions.isEmpty() &&
                !canRename && !canFormat && !canSmartExpand && !canFold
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
    onFormatDocument: () -> Unit,
    onSmartExpand: () -> Unit,
    onOpenLink: (DocumentLink) -> Unit,
    onApplyColorPresentation: (ColorInformation, ColorPresentation) -> Unit,
    onCodeLensClick: (CodeLens) -> Unit,
    onToggleFold: () -> Unit,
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

    if (state.isRenaming) {
        RenameDialog(
            currentName = state.symbolName,
            isApplying = state.isApplyingRename,
            onCancel = onCancelRename,
            onConfirm = onRenameConfirm
        )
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
        modifier = Modifier.widthIn(min = 260.dp, max = 420.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        tonalElevation = 3.dp,
        shadowElevation = 10.dp
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 460.dp)
                .fillMaxWidth()
        ) {
            SymbolActionHeader(
                state = state,
                copied = copied,
                onCopySymbol = {
                    onCopySymbol()
                    copied = true
                },
                onDismiss = onDismiss
            )

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(scrollState)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                ) {
                    if (state.isLoading &&
                        state.definitions.isEmpty() &&
                        state.declarations.isEmpty() &&
                        state.implementations.isEmpty() &&
                        state.typeDefinitions.isEmpty() &&
                        state.references.isEmpty() &&
                        state.codeActions.isEmpty() &&
                        !state.canRename
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "Finding symbol actions…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    NavigationGroup(
                        title = "Go to Definition",
                        icon = Icons.Rounded.Code,
                        targets = state.definitions,
                        onTargetClick = onTargetClick
                    )
                    NavigationGroup(
                        title = "Go to Declaration",
                        icon = Icons.Filled.Description,
                        targets = state.declarations,
                        onTargetClick = onTargetClick
                    )
                    NavigationGroup(
                        title = "Go to Implementation",
                        icon = Icons.Filled.Hub,
                        targets = state.implementations,
                        onTargetClick = onTargetClick
                    )
                    NavigationGroup(
                        title = "Go to Type Definition",
                        icon = Icons.Rounded.Search,
                        targets = state.typeDefinitions,
                        onTargetClick = onTargetClick
                    )
                    NavigationGroup(
                        title = "Find Usages",
                        icon = Icons.Filled.Hub,
                        targets = state.references,
                        onTargetClick = onTargetClick
                    )

                    val incomingTargets = remember(state.incomingCalls) {
                        state.incomingCalls.map { call ->
                            val f = LspNavigationService.uriToFile(call.from.uri)
                            val r = call.fromRanges.firstOrNull() ?: call.from.range
                            LspNavTarget(call.from.uri, r, f, "caller: ${call.from.name}")
                        }
                    }
                    val outgoingTargets = remember(state.outgoingCalls) {
                        state.outgoingCalls.map { call ->
                            val f = LspNavigationService.uriToFile(call.to.uri)
                            val r = call.fromRanges.firstOrNull() ?: call.to.range
                            LspNavTarget(call.to.uri, r, f, "calls: ${call.to.name}")
                        }
                    }

                    NavigationGroup(
                        title = "Callers (Incoming Calls)",
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        targets = incomingTargets,
                        onTargetClick = onTargetClick
                    )
                    NavigationGroup(
                        title = "Callees (Outgoing Calls)",
                        icon = Icons.AutoMirrored.Filled.ArrowForward,
                        targets = outgoingTargets,
                        onTargetClick = onTargetClick
                    )

                    val supertypeTargets = remember(state.supertypes) {
                        state.supertypes.map { item ->
                            val f = LspNavigationService.uriToFile(item.uri)
                            val preview = LspNavigationService.resolvePreviewText(
                                f,
                                item.selectionRange.start.line
                            ) ?: item.detail
                            LspNavTarget(item.uri, item.selectionRange, f, preview ?: item.name)
                        }
                    }
                    val subtypeTargets = remember(state.subtypes) {
                        state.subtypes.map { item ->
                            val f = LspNavigationService.uriToFile(item.uri)
                            val preview = LspNavigationService.resolvePreviewText(
                                f,
                                item.selectionRange.start.line
                            ) ?: item.detail
                            LspNavTarget(item.uri, item.selectionRange, f, preview ?: item.name)
                        }
                    }

                    NavigationGroup(
                        title = "Supertypes (Base Types)",
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        targets = supertypeTargets,
                        onTargetClick = onTargetClick
                    )
                    NavigationGroup(
                        title = "Subtypes (Derived Types)",
                        icon = Icons.AutoMirrored.Filled.ArrowForward,
                        targets = subtypeTargets,
                        onTargetClick = onTargetClick
                    )

                    if (state.documentLinks.isNotEmpty()) {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 4.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                        )
                        state.documentLinks.forEach { link ->
                            val label = link.target ?: link.tooltip ?: "Open Document Link"
                            MenuActionRow(
                                icon = Icons.Rounded.Link,
                                label = "Open Link: $label",
                                onClick = { onOpenLink(link) }
                            )
                        }
                    }

                    if (state.colorInfo != null) {
                        val info = state.colorInfo
                        val c = info.color
                        val a = (c.alpha * 255f).roundToInt().coerceIn(0, 255)
                        val r = (c.red * 255f).roundToInt().coerceIn(0, 255)
                        val g = (c.green * 255f).roundToInt().coerceIn(0, 255)
                        val b = (c.blue * 255f).roundToInt().coerceIn(0, 255)
                        val composeColor = androidx.compose.ui.graphics.Color(r, g, b, a)
                        val hex = String.format("#%02X%02X%02X%02X", a, r, g, b)

                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 4.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                modifier = Modifier.size(24.dp),
                                shape = RoundedCornerShape(4.dp),
                                color = composeColor,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {}
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "Color: $hex",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        if (state.colorPresentations.isNotEmpty()) {
                            FlowRow(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                state.colorPresentations.forEach { pres ->
                                    SuggestionChip(
                                        onClick = { onApplyColorPresentation(info, pres) },
                                        label = {
                                            Text(
                                                pres.label,
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (state.codeActions.isNotEmpty()) {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 4.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                        )
                        state.codeActions.forEach { either ->
                            CodeActionRow(either) { onCodeActionClick(either) }
                        }
                    }

                    if (state.codeLenses.isNotEmpty()) {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 4.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                        )
                        state.codeLenses.forEach { lens ->
                            val title = lens.command?.title ?: "Action"
                            MenuActionRow(
                                icon = Icons.Rounded.Code,
                                label = "Code Lens: $title",
                                onClick = { onCodeLensClick(lens) }
                            )
                        }
                    }

                    if (state.isEmpty) {
                        EmptyState(state.symbolName)
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    )
                    if (state.canRename) {
                        MenuActionRow(
                            icon = Icons.Filled.Edit,
                            label = "Rename",
                            onClick = onStartRename
                        )
                    }
                    if (state.canFormat) {
                        MenuActionRow(
                            icon = Icons.AutoMirrored.Filled.FormatAlignLeft,
                            label = "Format Document",
                            onClick = onFormatDocument
                        )
                    }
                    if (state.canSmartExpand) {
                        MenuActionRow(
                            icon = Icons.Rounded.ZoomOutMap,
                            label = "Expand Selection",
                            onClick = onSmartExpand
                        )
                    }
                    if (state.canFold) {
                        MenuActionRow(
                            icon = if (state.isFolded) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp,
                            label = if (state.isFolded) "Unfold Region" else "Fold Region",
                            onClick = onToggleFold
                        )
                    }
                    MenuActionRow(
                        icon = Icons.Rounded.SelectAll,
                        label = "Select Word",
                        onClick = onSelectWord
                    )
                }
            }
        }
    }
}


@Composable
private fun RenameDialog(
    currentName: String,
    isApplying: Boolean,
    onCancel: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var newName by remember(currentName) { mutableStateOf(currentName) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(10)
        runCatching { focusRequester.requestFocus() }
    }

    Dialog(onDismissRequest = { if (!isApplying) onCancel() }) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            ),
            tonalElevation = 6.dp,
            shadowElevation = 14.dp
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = 280.dp, max = 340.dp)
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
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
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
    }
}

@Composable
private fun SymbolActionHeader(
    state: SymbolDetailsState,
    copied: Boolean,
    onCopySymbol: () -> Unit,
    onDismiss: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            modifier = Modifier.size(30.dp),
            shape = RoundedCornerShape(9.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.primary
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.Code,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Spacer(Modifier.width(10.dp))

        Text(
            text = state.symbolName,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        IconButton(
            onClick = onCopySymbol,
            modifier = Modifier.size(32.dp)
        ) {
            Icon(
                imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                contentDescription = "Copy symbol name",
                modifier = Modifier.size(16.dp),
                tint = if (copied) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }

        IconButton(
            onClick = onDismiss,
            modifier = Modifier.size(32.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "Close",
                modifier = Modifier.size(17.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun HoverDocumentation(hoverDoc: String) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 48.dp, end = 12.dp, bottom = 6.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            val codeFontFamily = remember { FontFamily.Monospace }
            Markdown(
                content = hoverDoc,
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

@Composable
private fun CodeActionRow(
    action: Either<Command, CodeAction>,
    onClick: () -> Unit
) {
    val title = if (action.isRight) action.right.title else action.left.title
    val isPreferred = action.isRight && action.right.isPreferred == true
    MenuActionRow(
        icon = Icons.Rounded.AutoFixHigh,
        label = title,
        emphasized = isPreferred,
        labelMaxLines = 2,
        onClick = onClick
    )
}

@Composable
private fun EmptyState(symbolName: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Rounded.Info,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "No actions or locations found for '$symbolName'",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * IDE-style action row: leading icon tile, a primary action label, an optional location/subtitle,
 * and an optional trailing affordance.
 */
@Composable
private fun MenuActionRow(
    icon: ImageVector,
    label: String,
    subtitle: String? = null,
    emphasized: Boolean = false,
    labelMaxLines: Int = 1,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            modifier = Modifier.size(26.dp),
            shape = RoundedCornerShape(7.dp),
            color = if (emphasized) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHighest
            },
            contentColor = if (emphasized) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (emphasized) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = labelMaxLines,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        trailing?.invoke()
    }
}

@Composable
private fun MenuTextAction(
    label: String,
    onClick: () -> Unit
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.padding(start = 46.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium
        )
    }
}

/**
 * One navigation command, e.g. "Go to Definition". A single destination behaves like a direct
 * menu action; multiple destinations expand into an indented target list.
 */
@Composable
private fun NavigationGroup(
    title: String,
    icon: ImageVector,
    targets: List<LspNavTarget>,
    onTargetClick: (LspNavTarget) -> Unit,
    alwaysExpanded: Boolean = false
) {
    if (targets.isEmpty()) return

    var expanded by remember(targets) { mutableStateOf(alwaysExpanded) }
    val single = targets.size == 1
    val isExpanded = expanded || alwaysExpanded

    MenuActionRow(
        icon = icon,
        label = title,
        subtitle = if (single) {
            "${targets.first().fileName}:${targets.first().lineNumber}"
        } else {
            "${targets.size} locations"
        },
        trailing = if (single) {
            null
        } else {
            {
                Icon(
                    imageVector = if (isExpanded) {
                        Icons.Rounded.KeyboardArrowUp
                    } else {
                        Icons.Rounded.KeyboardArrowDown
                    },
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        onClick = {
            if (single) {
                onTargetClick(targets.first())
            } else {
                expanded = !expanded
            }
        }
    )

    if (!single && isExpanded) {
        targets.forEach { target ->
            TargetLocationRow(target) { onTargetClick(target) }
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
            .padding(start = 48.dp, end = 10.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = target.fileName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "L${target.lineNumber}:${target.columnNumber}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                )
            }

            if (!target.previewText.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = target.previewText,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(Modifier.width(6.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
        )
    }
}

