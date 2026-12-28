package org.cosmicide.core.editor.lsp

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.cosmicide.core.editor.folding.FoldingModel
import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.span.SpanManager
import org.cosmicide.core.editor.span.SquiggleStyle
import org.cosmicide.core.editor.state.EditorState
import org.eclipse.lsp4j.CodeAction
import org.eclipse.lsp4j.CodeActionParams
import org.eclipse.lsp4j.DefinitionParams
import org.eclipse.lsp4j.Diagnostic
import org.eclipse.lsp4j.DiagnosticSeverity
import org.eclipse.lsp4j.DocumentFormattingParams
import org.eclipse.lsp4j.FoldingRange
import org.eclipse.lsp4j.Location
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.SemanticTokens
import org.eclipse.lsp4j.SemanticTokensLegend
import org.eclipse.lsp4j.TextEdit
import org.eclipse.lsp4j.WorkspaceEdit
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class LspAdaptersTest {

    @Test
    fun testLspDiagnosticAdapter() {
        val buffer = TextBuffer("val a = 1\nval b = unresolved\nval c = 3")
        val spanManager = SpanManager(buffer)

        val diag = Diagnostic(
            Range(Position(1, 8), Position(1, 18)),
            "Unresolved reference: unresolved",
            DiagnosticSeverity.Error,
            "compiler"
        )

        LspDiagnosticAdapter.applyDiagnostics(listOf(diag), spanManager)

        val spans = spanManager.getSpansForLine(1)
        assertEquals(1, spans.size)
        val span = spans.first()
        assertEquals(8, span.startColumn)
        assertEquals(18, span.endColumn)
        assertEquals(SquiggleStyle.Wave, span.style.squiggleStyle)
        assertEquals(100, span.priority)
    }

    @Test
    fun testLspFoldingAdapter() {
        val buffer = TextBuffer((0..20).joinToString("\n") { "line $it" })
        val foldingModel = FoldingModel(buffer)

        val ranges = listOf(
            FoldingRange(2, 8),
            FoldingRange(12, 18)
        )

        LspFoldingAdapter.applyFoldingRanges(ranges, foldingModel)

        assertEquals(2, foldingModel.regions.size)
        assertEquals(2, foldingModel.regions[0].startLine)
        assertEquals(8, foldingModel.regions[0].endLine)
        assertEquals(12, foldingModel.regions[1].startLine)
        assertEquals(18, foldingModel.regions[1].endLine)

        foldingModel.toggleFold(2)
        assertEquals(21 - (8 - 2), foldingModel.visualLineCount)
        assertTrue(foldingModel.isPhysicalLineHidden(5))
    }

    @Test
    fun testLspSemanticTokensAdapter() {
        val buffer = TextBuffer("fun testFunction() {}")
        val spanManager = SpanManager(buffer)

        val legend = SemanticTokensLegend(
            listOf("keyword", "function", "variable"),
            emptyList()
        )

        // fun (line 0, col 0, len 3, type 0 "keyword")
        // testFunction (line 0, deltaCol 4 (col 4), len 12, type 1 "function")
        val tokens = SemanticTokens(listOf(0, 0, 3, 0, 0, 0, 4, 12, 1, 0))

        LspSemanticTokensAdapter.applySemanticTokens(tokens, legend, spanManager)

        val spans = spanManager.getSpansForLine(0)
        assertEquals(2, spans.size)

        assertEquals(0, spans[0].startColumn)
        assertEquals(3, spans[0].endColumn)

        assertEquals(4, spans[1].startColumn)
        assertEquals(16, spans[1].endColumn)
    }

    @Test
    fun testLspEditorCoordinatorFull() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Unconfined)

        val fileUri = URI("file:///app/src/Main.kt")
        val externalUri = URI("file:///app/src/Other.kt")
        val buffer = TextBuffer("fun main() {\n    val x = 1\n}")
        val state = EditorState(buffer)

        var navigatedUri: URI? = null
        var navigatedLine = -1
        var messageShown: String? = null

        val callbacks = LspEditorCallbacks(
            onNavigate = { uri, line, _ ->
                navigatedUri = uri
                navigatedLine = line
            },
            onShowMessage = { msg, _ ->
                messageShown = msg
            }
        )

        val mockClient = object : LspServerClient {
            override suspend fun formatting(params: DocumentFormattingParams): List<TextEdit> {
                return listOf(
                    TextEdit(Range(Position(0, 0), Position(0, 3)), "function")
                )
            }

            override suspend fun definition(params: DefinitionParams): Either<List<Location>, List<org.eclipse.lsp4j.LocationLink>> {
                return Either.forLeft(listOf(Location(externalUri.toString(), Range(Position(42, 5), Position(42, 10)))))
            }

            override suspend fun codeAction(params: CodeActionParams): List<Either<org.eclipse.lsp4j.Command, CodeAction>> {
                val action = CodeAction("Import symbol").apply {
                    edit = WorkspaceEdit(mapOf(fileUri.toString() to listOf(TextEdit(Range(Position(0, 0), Position(0, 0)), "// import\n"))))
                }
                return listOf(Either.forRight(action))
            }
        }

        val coordinator = LspEditorCoordinator(
            state = state,
            uri = fileUri,
            client = mockClient,
            scope = scope,
            callbacks = callbacks,
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined
        )

        // 1. Diagnostics test
        val diag = Diagnostic(
            Range(Position(1, 4), Position(1, 9)),
            "Unused variable x",
            DiagnosticSeverity.Warning,
            "kotlin"
        )
        coordinator.setDiagnostics(listOf(diag))

        assertEquals(1, coordinator.currentDiagnostics.size)
        val spans = state.spanManager.getSpansForLine(1)
        assertTrue(spans.isNotEmpty())

        // Cursor moved to diagnostic line 1, col 5
        coordinator.onCursorPositionChanged(TextPosition(1, 5))

        assertNotNull(coordinator.activeDiagnostic)
        assertEquals("Unused variable x", LspDiagnosticAdapter.extractMessage(coordinator.activeDiagnostic!!))

        // 2. Definition test (external file -> onNavigate callback)
        coordinator.goToDefinition()

        assertEquals(externalUri, navigatedUri)
        assertEquals(42, navigatedLine)

        // 3. Formatting test
        coordinator.formatDocument()

        assertTrue(state.buffer.getText().startsWith("function"))
        assertEquals("Document formatted", messageShown)

        // 4. Quick fix test
        val fixes = coordinator.activeQuickFixes
        assertTrue(fixes.isNotEmpty())
        coordinator.applyFirstQuickFix()

        assertTrue(state.buffer.getText().startsWith("// import\n"))

        // 5. Selection actions test
        val actions = coordinator.createSelectionActions()
        assertTrue(actions.any { it.id == "lsp_definition" })
        assertTrue(actions.any { it.id == "lsp_format" })

        // 6. Native diagnostic manager verification
        assertEquals(1, state.diagnosticManager.diagnostics.size)
        assertEquals("Unused variable x", state.diagnosticManager.diagnostics.first().message)

        coordinator.dispose()
    }

    @Test
    fun testLspCompletionAdapter() {
        val lspItem = org.eclipse.lsp4j.CompletionItem("myFunc").apply {
            kind = org.eclipse.lsp4j.CompletionItemKind.Function
            detail = "() -> Unit"
            insertText = "myFunc()"
            preselect = true
            labelDetails = org.eclipse.lsp4j.CompletionItemLabelDetails().apply {
                detail = "(x: Int, y: Int)"
                description = "math.geometry"
            }
        }

        val item = LspCompletionAdapter.toCompletionItem(lspItem)
        assertEquals("myFunc", item.label)
        assertEquals(org.cosmicide.core.editor.completion.CompletionItemKind.Function, item.kind)
        assertEquals("() -> Unit", item.detail)
        assertEquals("myFunc()", item.insertText)
        assertEquals("(x: Int, y: Int)", item.signature)
        assertEquals("math.geometry", item.originModule)
        assertTrue(item.isPreselected)
    }

    @Test
    fun testLspSnippetParser() {
        val parsed1 = LspSnippetParser.parse("print(\$1)")
        assertEquals("print()", parsed1.cleanText)
        assertEquals(6, parsed1.cursorOffset)

        val parsed2 = LspSnippetParser.parse("func(\${1:arg1}, \${2:arg2})\$0")
        assertEquals("func(arg1, arg2)", parsed2.cleanText)
        assertEquals(5, parsed2.cursorOffset)

        val parsed3 = LspSnippetParser.parse("def \${1:my_func}():")
        assertEquals("def my_func():", parsed3.cleanText)
        assertEquals(4, parsed3.cursorOffset)
    }

    @Test
    fun testSnippetOnInsertPlacesCursorAndAppliesAutoImports() {
        val buffer = TextBuffer("val res = calc")
        val state = EditorState(buffer)
        state.setCursor(TextPosition(0, 14))

        val lspItem = org.eclipse.lsp4j.CompletionItem("calculate").apply {
            insertTextFormat = org.eclipse.lsp4j.InsertTextFormat.Snippet
            insertText = "calculate(\$1)"
            additionalTextEdits = listOf(
                org.eclipse.lsp4j.TextEdit(
                    org.eclipse.lsp4j.Range(org.eclipse.lsp4j.Position(0, 0), org.eclipse.lsp4j.Position(0, 0)),
                    "import math\n"
                )
            )
        }

        val item = LspCompletionAdapter.toCompletionItem(lspItem)
        state.completionManager.show(listOf(item), TextPosition(0, 10))

        // Apply completion item
        item.onInsert?.invoke(state, item)

        // Buffer should have auto-imported on line 0, and calculate() on line 1
        val fullText = state.buffer.getText()
        assertTrue(fullText.startsWith("import math\n"))
        assertTrue(fullText.contains("val res = calculate()"))

        // Cursor should be inside the parentheses of calculate(|)
        assertEquals(1, state.cursorPosition.line)
        assertEquals("val res = calculate(".length, state.cursorPosition.column)
    }

    @Test
    fun testLspSnippetCompletionWithMethodSignatureAndTabstop() {
        val buffer = TextBuffer("System.out.pr")
        val state = EditorState(buffer)
        state.setCursor(TextPosition(0, 13))

        val lspItem = org.eclipse.lsp4j.CompletionItem("println").apply {
            kind = org.eclipse.lsp4j.CompletionItemKind.Method
            insertTextFormat = org.eclipse.lsp4j.InsertTextFormat.Snippet
            insertText = "println(\$1);"
        }

        val item = LspCompletionAdapter.toCompletionItem(lspItem)
        state.completionManager.show(listOf(item), TextPosition(0, 11))

        item.onInsert?.invoke(state, item)

        // Should complete to System.out.println();
        assertEquals("System.out.println();", state.buffer.getText())
        // Cursor should be placed inside the brackets: System.out.println(|);
        assertEquals(0, state.cursorPosition.line)
        assertEquals("System.out.println(".length, state.cursorPosition.column)
    }

    @Test
    fun testLspCompletionItemDefaultsInheritance() {
        val buffer = TextBuffer("System.out.pr")
        val state = EditorState(buffer)
        state.setCursor(TextPosition(0, 13))

        val defaults = org.eclipse.lsp4j.CompletionItemDefaults().apply {
            insertTextFormat = org.eclipse.lsp4j.InsertTextFormat.Snippet
            editRange = org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(
                org.eclipse.lsp4j.Range(org.eclipse.lsp4j.Position(0, 11), org.eclipse.lsp4j.Position(0, 13))
            )
        }

        val lspItem = org.eclipse.lsp4j.CompletionItem("println").apply {
            insertText = "println(\$1);"
        }

        val item = LspCompletionAdapter.toCompletionItem(lspItem, itemDefaults = defaults)
        state.completionManager.show(listOf(item), TextPosition(0, 11))

        item.onInsert?.invoke(state, item)

        assertEquals("System.out.println();", state.buffer.getText())
        assertEquals("System.out.println(".length, state.cursorPosition.column)
    }

    @Test
    fun testLspCompletionExecutesAttachedCommand() {
        val buffer = TextBuffer("test.")
        val state = EditorState(buffer)
        state.setCursor(TextPosition(0, 5))

        var executedCommand: org.eclipse.lsp4j.Command? = null
        val lspItem = org.eclipse.lsp4j.CompletionItem("foo").apply {
            insertText = "foo()"
            command = org.eclipse.lsp4j.Command("Trigger Parameter Hints", "editor.action.triggerParameterHints")
        }

        val item = LspCompletionAdapter.toCompletionItem(
            lspItem = lspItem,
            onExecuteCommand = { cmd -> executedCommand = cmd }
        )
        state.completionManager.show(listOf(item), TextPosition(0, 5))

        item.onInsert?.invoke(state, item)

        assertEquals("test.foo()", state.buffer.getText())
        assertNotNull(executedCommand)
        assertEquals("editor.action.triggerParameterHints", executedCommand?.command)
    }

    @Test
    fun testPlainTextMethodCompletionInsertsParensAndPositionsCursor() {
        val buffer = TextBuffer("System.out.pr")
        val state = EditorState(buffer)
        state.setCursor(TextPosition(0, 13))

        val lspItem = org.eclipse.lsp4j.CompletionItem("println").apply {
            kind = org.eclipse.lsp4j.CompletionItemKind.Method
            labelDetails = org.eclipse.lsp4j.CompletionItemLabelDetails().apply {
                detail = "(boolean x)"
                description = "void"
            }
        }

        val item = LspCompletionAdapter.toCompletionItem(lspItem)
        assertEquals("(boolean x)", item.signature)
        assertEquals("void", item.returnType)
        org.junit.Assert.assertNull(item.originModule)

        state.completionManager.show(listOf(item), TextPosition(0, 11))
        item.onInsert?.invoke(state, item)

        assertEquals("System.out.println()", state.buffer.getText())
        // Cursor placed inside brackets: System.out.println(|)
        assertEquals(0, state.cursorPosition.line)
        assertEquals("System.out.println(".length, state.cursorPosition.column)
    }

    @Test
    fun testClangdSnippetSelectsFirstPlaceholderAndAdvancesOnEnter() {
        val buffer = TextBuffer("ato")
        val state = EditorState(buffer)
        state.setCursor(TextPosition(0, 3))

        val lspItem = org.eclipse.lsp4j.CompletionItem("atoll").apply {
            kind = org.eclipse.lsp4j.CompletionItemKind.Function
            insertTextFormat = org.eclipse.lsp4j.InsertTextFormat.Snippet
            insertText = "atoll(\${1:const char *nptr})"
        }

        val item = LspCompletionAdapter.toCompletionItem(lspItem)
        state.completionManager.show(listOf(item), TextPosition(0, 0))
        item.onInsert?.invoke(state, item)

        assertEquals("atoll(const char *nptr)", state.buffer.getText())
        assertTrue(state.snippetSessionManager.isActive)
        assertEquals("const char *nptr", state.selectedText)

        // Typing replaces the selected placeholder (including quote auto-close without wrapping)
        state.insertTextWithAutoClose("\"", autoCloseBrackets = true)
        state.insertText("123")
        assertEquals("atoll(\"123\")", state.buffer.getText())

        // Pressing Enter completes the only placeholder and moves cursor after ')'
        assertTrue(state.snippetSessionManager.nextTabstop())
        assertEquals(false, state.snippetSessionManager.isActive)
        assertEquals(TextPosition(0, "atoll(\"123\")".length), state.cursorPosition)
    }

    @Test
    fun testMultiPlaceholderSnippetNavigatesAndExitsAfterClosingBracket() {
        val buffer = TextBuffer("mem")
        val state = EditorState(buffer)
        state.setCursor(TextPosition(0, 3))

        val lspItem = org.eclipse.lsp4j.CompletionItem("memcpy").apply {
            kind = org.eclipse.lsp4j.CompletionItemKind.Function
            insertTextFormat = org.eclipse.lsp4j.InsertTextFormat.Snippet
            insertText = "memcpy(\${1:void *dst}, \${2:const void *src}, \${3:size_t n})"
        }

        val item = LspCompletionAdapter.toCompletionItem(lspItem)
        state.completionManager.show(listOf(item), TextPosition(0, 0))
        item.onInsert?.invoke(state, item)

        assertEquals("void *dst", state.selectedText)
        state.insertText("dst")

        assertTrue(state.snippetSessionManager.nextTabstop())
        assertEquals("const void *src", state.selectedText)
        state.insertText("src")

        assertTrue(state.snippetSessionManager.nextTabstop())
        assertEquals("size_t n", state.selectedText)
        state.insertText("n")

        assertTrue(state.snippetSessionManager.nextTabstop())
        assertEquals("memcpy(dst, src, n)", state.buffer.getText())
        assertEquals(false, state.snippetSessionManager.isActive)
        assertEquals(TextPosition(0, "memcpy(dst, src, n)".length), state.cursorPosition)
    }

    @Test
    fun testInlayHintParamsRangeBounds() = runBlocking {
        val buffer = TextBuffer("class Foo {\n    val bar = 42\n}")
        val state = EditorState(buffer)
        val fileUri = URI("file:///Foo.kt")

        var queriedRange: org.eclipse.lsp4j.Range? = null
        val mockClient = object : LspServerClient {
            override suspend fun inlayHint(params: org.eclipse.lsp4j.InlayHintParams): List<org.eclipse.lsp4j.InlayHint> {
                queriedRange = params.range
                return listOf(
                    org.eclipse.lsp4j.InlayHint(
                        org.eclipse.lsp4j.Position(1, 11),
                        org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(": Int")
                    ).apply {
                        kind = org.eclipse.lsp4j.InlayHintKind.Type
                    }
                )
            }
        }

        val coord = LspEditorCoordinator(
            state = state,
            uri = fileUri,
            client = mockClient,
            scope = this,
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined
        )

        coord.refreshInlayHints()

        // Verify queried range is within bounds: end line must be 2 (lineCount - 1), not lineCount
        assertNotNull(queriedRange)
        assertEquals(0, queriedRange!!.start.line)
        assertEquals(0, queriedRange.start.character)
        assertEquals(2, queriedRange.end.line)
        assertEquals(1, queriedRange.end.character)

        // Verify hints updated in state
        val hints = state.inlayHintManager.getHintsForLine(1)
        assertEquals(1, hints.size)
        assertEquals(": Int", hints.first().label)
    }

    @Test
    fun testLspSemanticTokensGeneratorPython() {
        val code = """
            # A single line comment
            '''Triple quote comment'''
            from os import path
            def calculate_total(a, b):
                try:
                    return a + b
                except Exception as e:
                    print("Error: " + str(e))
        """.trimIndent()
        val buffer = TextBuffer(code)

        val tokens = LspSemanticTokensGenerator.generateSemanticTokens(buffer, "python")
        assertNotNull(tokens.data)
        assertTrue(tokens.data.isNotEmpty())
        assertEquals(0, tokens.data.size % 5)

        val spanManager = SpanManager(buffer)
        LspSemanticTokensAdapter.applySemanticTokens(tokens, null, spanManager)

        // Line 0: # A single line comment
        val line0Spans = spanManager.getSpansForLine(0)
        assertEquals(1, line0Spans.size)
        assertEquals(0, line0Spans[0].startColumn)
        assertEquals(23, line0Spans[0].endColumn)

        // Line 1: '''Triple quote comment'''
        val line1Spans = spanManager.getSpansForLine(1)
        assertEquals(1, line1Spans.size)

        // Line 2: from os import path -> keywords "from", "import"
        val line2Spans = spanManager.getSpansForLine(2)
        assertTrue(line2Spans.any { it.startColumn == 0 && it.endColumn == 4 }) // "from"
        assertTrue(line2Spans.any { it.startColumn == 8 && it.endColumn == 14 }) // "import"

        // Line 3: def calculate_total(a, b) -> keyword "def", function "calculate_total"
        val line3Spans = spanManager.getSpansForLine(3)
        assertTrue(line3Spans.any { it.startColumn == 0 && it.endColumn == 3 }) // "def"
        assertTrue(line3Spans.any { it.startColumn == 4 && it.endColumn == 19 }) // "calculate_total"

        // Line 4: try: -> keyword "try"
        val line4Spans = spanManager.getSpansForLine(4)
        assertTrue(line4Spans.any { it.endColumn - it.startColumn == 3 }) // "try"

        // Line 6: except Exception as e: -> keyword "except", keyword "as", type "Exception"
        val line6Spans = spanManager.getSpansForLine(6)
        assertTrue(line6Spans.any { it.startColumn == 4 && it.endColumn == 10 }) // "except"
        assertTrue(line6Spans.any { it.startColumn == 11 && it.endColumn == 20 }) // "Exception"
        assertTrue(line6Spans.any { it.startColumn == 21 && it.endColumn == 23 }) // "as"
    }

    @Test
    fun testLspSemanticTokensGeneratorLua() {
        val code = """
            -- Line comment
            --[[ Block comment ]]
            local function greet(name)
                print("Hello " .. name)
            end
        """.trimIndent()
        val buffer = TextBuffer(code)

        val tokens = LspSemanticTokensGenerator.generateSemanticTokens(buffer, "lua")
        assertNotNull(tokens.data)
        assertTrue(tokens.data.isNotEmpty())

        val spanManager = SpanManager(buffer)
        LspSemanticTokensAdapter.applySemanticTokens(tokens, null, spanManager)

        // Line 0: -- Line comment
        val line0 = spanManager.getSpansForLine(0)
        assertEquals(1, line0.size)

        // Line 1: --[[ Block comment ]]
        val line1 = spanManager.getSpansForLine(1)
        assertEquals(1, line1.size)

        // Line 2: local function greet(name) -> "local", "function", "greet"
        val line2 = spanManager.getSpansForLine(2)
        assertTrue(line2.any { it.startColumn == 0 && it.endColumn == 5 }) // "local"
        assertTrue(line2.any { it.startColumn == 6 && it.endColumn == 14 }) // "function"
        assertTrue(line2.any { it.startColumn == 15 && it.endColumn == 20 }) // "greet"
    }

    @Test
    fun testInlayHintAdapter() {
        val lspHint = org.eclipse.lsp4j.InlayHint(
            Position(2, 10),
            Either.forLeft(": String")
        ).apply {
            kind = org.eclipse.lsp4j.InlayHintKind.Type
            paddingLeft = true
        }

        val item = LspInlayHintAdapter.toInlayHintItem(lspHint)
        assertEquals(2, item.position.line)
        assertEquals(10, item.position.column)
        assertEquals(": String", item.label)
        assertEquals(org.cosmicide.core.editor.inlay.InlayHintKind.Type, item.kind)
        assertTrue(item.paddingLeft)
    }

    @Test
    fun testHoverAdapter() {
        val markup = org.eclipse.lsp4j.MarkupContent(
            org.eclipse.lsp4j.MarkupKind.MARKDOWN,
            "```kotlin\nfun calculate(offset: Int): Int\n```\nCalculates the offset position."
        )
        val lspHover = org.eclipse.lsp4j.Hover(
            markup,
            Range(Position(5, 4), Position(5, 13))
        )

        val info = LspHoverAdapter.toHoverInfo(lspHover, TextPosition(5, 6))
        assertNotNull(info)
        assertEquals(5, info!!.position.line)
        assertEquals(6, info.position.column)
        assertTrue(info.content.contains("fun calculate"))
        assertTrue(info.content.contains("Calculates the offset position."))
        assertNotNull(info.range)
        assertEquals(5, info.range?.start?.line)
        assertEquals(4, info.range?.start?.column)
        assertEquals(13, info.range?.end?.column)
    }

    @Test
    fun testSignatureHelpAdapter() {
        val param1 = org.eclipse.lsp4j.ParameterInformation().apply {
            label = Either.forLeft("offset: Int")
            documentation = Either.forLeft("The initial scroll offset.")
        }
        val param2 = org.eclipse.lsp4j.ParameterInformation().apply {
            label = Either.forLeft("limit: Int")
            documentation = Either.forLeft("Maximum number of items.")
        }
        val sigInfo = org.eclipse.lsp4j.SignatureInformation().apply {
            label = "fun query(offset: Int, limit: Int): List<Item>"
            documentation = Either.forLeft("Executes a paginated query.")
            parameters = listOf(param1, param2)
        }
        val lspHelp = org.eclipse.lsp4j.SignatureHelp().apply {
            signatures = listOf(sigInfo)
            activeSignature = 0
            activeParameter = 1
        }

        val info = LspSignatureHelpAdapter.toSignatureHelpInfo(lspHelp)
        assertNotNull(info)
        assertEquals(0, info!!.activeSignature)
        assertEquals(1, info.activeParameter)
        assertEquals(1, info.signatures.size)
        val sig = info.signatures.first()
        assertEquals("fun query(offset: Int, limit: Int): List<Item>", sig.label)
        assertEquals(2, sig.parameters.size)
        assertEquals("limit: Int", sig.parameters[1].label)
        assertEquals("Maximum number of items.", sig.parameters[1].documentation)
    }

    @Test
    fun testApplyTextEditsReverseSorting() {
        val buffer = TextBuffer("hello world test")
        val edits = listOf(
            TextEdit(Range(Position(0, 0), Position(0, 5)), "hi"),
            TextEdit(Range(Position(0, 12), Position(0, 16)), "check")
        )
        val sorted = edits.withIndex().sortedWith { a, b ->
            val endCmp = b.value.range.end.character.compareTo(a.value.range.end.character)
            if (endCmp != 0) endCmp else b.index.compareTo(a.index)
        }
        for (indexedEdit in sorted) {
            val range = indexedEdit.value.range
            val r = org.cosmicide.core.editor.model.TextRange(
                TextPosition(range.start.line, range.start.character),
                TextPosition(range.end.line, range.end.character)
            )
            buffer.replace(r, indexedEdit.value.newText)
        }
        assertEquals("hi world check", buffer.getText())
    }

    @Test
    fun testOnTypeFormattingInCoordinator() = runBlocking {
        val buffer = TextBuffer("fun foo() {\n")
        val state = EditorState(buffer)
        val mockClient = object : LspServerClient {
            override val serverCapabilities = org.eclipse.lsp4j.ServerCapabilities().apply {
                documentOnTypeFormattingProvider = org.eclipse.lsp4j.DocumentOnTypeFormattingOptions("}", listOf(";"))
            }

            override suspend fun onTypeFormatting(params: org.eclipse.lsp4j.DocumentOnTypeFormattingParams): List<TextEdit>? {
                if (params.ch == "}") {
                    return listOf(TextEdit(Range(Position(0, 11), Position(0, 11)), "  "))
                }
                return null
            }
        }

        val coord = LspEditorCoordinator(
            state = state,
            uri = URI("file:///test.kt"),
            client = mockClient,
            scope = this,
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined
        )

        coord.checkOnTypeFormatting('}', TextPosition(0, 11))
        assertEquals("fun foo() {  \n", state.buffer.getText())
    }

    @Test
    fun testSelectionRangeExpandAndShrink() = runBlocking {
        val buffer = TextBuffer("fun test() { val x = 42 }")
        val state = EditorState(buffer)
        state.cursorPosition = TextPosition(0, 21) // at "42"

        val innerRange = org.eclipse.lsp4j.SelectionRange().apply {
            range = Range(Position(0, 21), Position(0, 23)) // "42"
            parent = org.eclipse.lsp4j.SelectionRange().apply {
                range = Range(Position(0, 13), Position(0, 23)) // "val x = 42"
                parent = org.eclipse.lsp4j.SelectionRange().apply {
                    range = Range(Position(0, 0), Position(0, 25)) // entire function
                }
            }
        }

        val mockClient = object : LspServerClient {
            override suspend fun selectionRange(params: org.eclipse.lsp4j.SelectionRangeParams): List<org.eclipse.lsp4j.SelectionRange> {
                return listOf(innerRange)
            }
        }

        val coord = LspEditorCoordinator(
            state = state,
            uri = URI("file:///test.kt"),
            client = mockClient,
            scope = this,
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined
        )

        // First expand: selects "42"
        assertTrue(coord.expandSelection())
        assertEquals(TextPosition(0, 21), state.selection.start)
        assertEquals(TextPosition(0, 23), state.selection.end)

        // Second expand: selects "val x = 42"
        assertTrue(coord.expandSelection())
        assertEquals(TextPosition(0, 13), state.selection.start)
        assertEquals(TextPosition(0, 23), state.selection.end)

        // Third expand: selects whole line "fun test() { val x = 42 }"
        assertTrue(coord.expandSelection())
        assertEquals(TextPosition(0, 0), state.selection.start)
        assertEquals(TextPosition(0, 25), state.selection.end)

        // Shrink once: back to "val x = 42"
        assertTrue(coord.shrinkSelection())
        assertEquals(TextPosition(0, 13), state.selection.start)
        assertEquals(TextPosition(0, 23), state.selection.end)

        // Shrink twice: back to "42"
        assertTrue(coord.shrinkSelection())
        assertEquals(TextPosition(0, 21), state.selection.start)
        assertEquals(TextPosition(0, 23), state.selection.end)
    }

    @Test
    fun testDocumentLinksInCoordinator() = runBlocking {
        val buffer = TextBuffer("// See https://example.com for docs")
        val state = EditorState(buffer)
        val testLink = org.eclipse.lsp4j.DocumentLink(
            Range(Position(0, 7), Position(0, 26)),
            "https://example.com"
        )
        val mockClient = object : LspServerClient {
            override suspend fun documentLink(params: org.eclipse.lsp4j.DocumentLinkParams): List<org.eclipse.lsp4j.DocumentLink> {
                return listOf(testLink)
            }
        }

        val coord = LspEditorCoordinator(
            state = state,
            uri = URI("file:///test.kt"),
            client = mockClient,
            scope = this,
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined
        )

        coord.refreshDocumentLinks()
        assertEquals(1, coord.documentLinks.size)
        val linkAt = coord.findDocumentLinkAt(TextPosition(0, 10))
        assertNotNull(linkAt)
        assertEquals("https://example.com", linkAt?.target)
    }

    @Test
    fun testCodeLensExecution() = runBlocking {
        val buffer = TextBuffer("fun main() {}")
        val state = EditorState(buffer)
        var commandExecuted: String? = null
        val lens = org.eclipse.lsp4j.CodeLens(
            Range(Position(0, 0), Position(0, 10)),
            org.eclipse.lsp4j.Command("Run", "cosmic.run", listOf("main")),
            null
        )
        val mockClient = object : LspServerClient {
            override suspend fun codeLens(params: org.eclipse.lsp4j.CodeLensParams): List<org.eclipse.lsp4j.CodeLens> {
                return listOf(lens)
            }
            override suspend fun executeCommand(params: org.eclipse.lsp4j.ExecuteCommandParams): Any {
                commandExecuted = params.command
                return true
            }
        }

        val coord = LspEditorCoordinator(
            state = state,
            uri = URI("file:///test.kt"),
            client = mockClient,
            scope = this,
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined
        )

        coord.refreshCodeLenses()
        assertEquals(1, coord.codeLenses.size)
        assertTrue(coord.executeCodeLens(coord.codeLenses.first()))
        assertEquals("cosmic.run", commandExecuted)
    }

    @Test
    fun testHierarchiesInCoordinator() = runBlocking {
        val buffer = TextBuffer("class Base\nclass Derived : Base()")
        val state = EditorState(buffer)
        val baseItem = org.eclipse.lsp4j.TypeHierarchyItem(
            "Base",
            org.eclipse.lsp4j.SymbolKind.Class,
            "file:///test.kt",
            Range(Position(0, 6), Position(0, 10)),
            Range(Position(0, 6), Position(0, 10))
        )
        val derivedItem = org.eclipse.lsp4j.TypeHierarchyItem(
            "Derived",
            org.eclipse.lsp4j.SymbolKind.Class,
            "file:///test.kt",
            Range(Position(1, 6), Position(1, 13)),
            Range(Position(1, 6), Position(1, 13))
        )

        val mockClient = object : LspServerClient {
            override suspend fun prepareTypeHierarchy(params: org.eclipse.lsp4j.TypeHierarchyPrepareParams): List<org.eclipse.lsp4j.TypeHierarchyItem> {
                return listOf(baseItem)
            }
            override suspend fun typeHierarchySubtypes(params: org.eclipse.lsp4j.TypeHierarchySubtypesParams): List<org.eclipse.lsp4j.TypeHierarchyItem> {
                return listOf(derivedItem)
            }
        }

        val coord = LspEditorCoordinator(
            state = state,
            uri = URI("file:///test.kt"),
            client = mockClient,
            scope = this,
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined
        )

        val prepared = coord.prepareTypeHierarchy(TextPosition(0, 7))
        assertEquals(1, prepared.size)
        assertEquals("Base", prepared.first().name)

        val subtypes = coord.getSubtypes(prepared.first())
        assertEquals(1, subtypes.size)
        assertEquals("Derived", subtypes.first().name)
    }

    @Test
    fun testAsyncLspAttachment() = runBlocking {
        val buffer = TextBuffer("val a = 1")
        val state = EditorState(buffer)
        val fileUri = URI("file:///test.kt")

        var didOpenText: String? = null
        val mockClient = object : LspServerClient {
            override fun didOpen(params: org.eclipse.lsp4j.DidOpenTextDocumentParams) {
                didOpenText = params.textDocument.text
            }
        }

        // Initially attach asynchronously with simulated deferred client
        val coord = state.attachLspAsync(
            uri = fileUri,
            scope = this,
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined,
            clientProvider = {
                // While "connecting" in background, user edits buffer
                mockClient
            }
        )

        // Verify connected and didOpen sent with current text
        assertTrue(coord.isConnected)
        assertFalse(coord.isConnecting)
        assertEquals("val a = 1", didOpenText)

        // Disconnect gracefully
        coord.disconnect()
        assertEquals(LspConnectionStatus.Disconnected, coord.connectionStatus)
    }

    @Test
    fun testAsyncLspFailureGraceful() = runBlocking {
        val buffer = TextBuffer("val a = 1")
        val state = EditorState(buffer)
        val fileUri = URI("file:///test.kt")

        val coord = state.attachLspAsync(
            uri = fileUri,
            scope = this,
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined,
            clientProvider = {
                throw IllegalStateException("Server binary not found")
            }
        )

        // Coordinator should transition to error state without crashing editor
        assertTrue(coord.connectionStatus is LspConnectionStatus.Error)
        assertFalse(coord.isConnected)

        // Editor buffer should still be 100% active and editable
        state.buffer.insert(TextPosition(0, 9), "\nval b = 2")
        assertEquals("val a = 1\nval b = 2", state.buffer.getText())
    }
}
