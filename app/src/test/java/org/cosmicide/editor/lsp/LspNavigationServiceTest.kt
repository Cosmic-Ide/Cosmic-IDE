package org.cosmicide.editor.lsp

import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.editor.navigation.EditorNavigationCoordinator
import org.cosmicide.editor.navigation.NavigationTarget
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.ServerCapabilities
import org.eclipse.lsp4j.TextEdit
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LspNavigationServiceTest {

    @Test
    fun `uriToFile parses valid file URI and ignores invalid schemes`() {
        val fileUri = "file:///home/user/project/src/Main.kt"
        val parsed = LspNavigationService.uriToFile(fileUri)
        assertNotNull(parsed)
        assertEquals("/home/user/project/src/Main.kt", parsed?.path)

        assertNull(LspNavigationService.uriToFile("http://example.com/Main.kt"))
        assertNull(LspNavigationService.uriToFile("invalid:uri::format"))
    }

    @Test
    fun `detects server capabilities correctly`() {
        val emptyCaps = ServerCapabilities()
        assertFalse(emptyCaps.supportsDefinition())
        assertFalse(emptyCaps.supportsDeclaration())
        assertFalse(emptyCaps.supportsImplementation())
        assertFalse(emptyCaps.supportsTypeDefinition())
        assertFalse(emptyCaps.supportsReferences())
        assertFalse(emptyCaps.supportsRename())
        assertFalse(emptyCaps.supportsCodeAction())
        assertFalse(emptyCaps.supportsHover())
        assertFalse(emptyCaps.supportsWorkspaceSymbol())
        assertFalse(emptyCaps.supportsDocumentSymbol())
        assertFalse(emptyCaps.supportsCallHierarchy())
        assertFalse(emptyCaps.supportsInlayHints())
        assertFalse(emptyCaps.supportsSemanticTokens())
        assertFalse(emptyCaps.supportsFormatting())
        assertFalse(emptyCaps.supportsRangeFormatting())
        assertFalse(emptyCaps.supportsDocumentHighlight())
        assertFalse(emptyCaps.supportsSelectionRange())
        assertFalse(emptyCaps.supportsDocumentLink())
        assertFalse(emptyCaps.supportsDocumentColor())
        assertFalse(emptyCaps.supportsTypeHierarchy())
        assertFalse(emptyCaps.supportsFoldingRange())
        assertFalse(emptyCaps.supportsCodeLens())
        assertFalse(emptyCaps.supportsOnTypeFormatting())
        assertFalse(emptyCaps.hasAnySymbolAction())

        val fullCaps = ServerCapabilities().apply {
            definitionProvider = Either.forLeft(true)
            declarationProvider = Either.forLeft(true)
            implementationProvider = Either.forLeft(true)
            typeDefinitionProvider = Either.forLeft(true)
            referencesProvider = Either.forLeft(true)
            renameProvider = Either.forLeft(true)
            codeActionProvider = Either.forLeft(true)
            hoverProvider = Either.forLeft(true)
            workspaceSymbolProvider = Either.forLeft(true)
            documentSymbolProvider = Either.forLeft(true)
            callHierarchyProvider = Either.forLeft(true)
            inlayHintProvider = Either.forLeft(true)
            semanticTokensProvider = org.eclipse.lsp4j.SemanticTokensWithRegistrationOptions()
            documentFormattingProvider = Either.forLeft(true)
            documentRangeFormattingProvider = Either.forLeft(true)
            documentHighlightProvider = Either.forLeft(true)
            selectionRangeProvider = Either.forLeft(true)
            documentLinkProvider = org.eclipse.lsp4j.DocumentLinkOptions()
            colorProvider = Either.forLeft(true)
            typeHierarchyProvider = Either.forLeft(true)
            foldingRangeProvider = Either.forLeft(true)
            codeLensProvider = org.eclipse.lsp4j.CodeLensOptions()
            documentOnTypeFormattingProvider =
                org.eclipse.lsp4j.DocumentOnTypeFormattingOptions(";", listOf("}", "\n"))
        }

        assertTrue(fullCaps.supportsDefinition())
        assertTrue(fullCaps.supportsDeclaration())
        assertTrue(fullCaps.supportsImplementation())
        assertTrue(fullCaps.supportsTypeDefinition())
        assertTrue(fullCaps.supportsReferences())
        assertTrue(fullCaps.supportsRename())
        assertTrue(fullCaps.supportsCodeAction())
        assertTrue(fullCaps.supportsHover())
        assertTrue(fullCaps.supportsWorkspaceSymbol())
        assertTrue(fullCaps.supportsDocumentSymbol())
        assertTrue(fullCaps.supportsCallHierarchy())
        assertTrue(fullCaps.supportsInlayHints())
        assertTrue(fullCaps.supportsSemanticTokens())
        assertTrue(fullCaps.supportsFormatting())
        assertTrue(fullCaps.supportsRangeFormatting())
        assertTrue(fullCaps.supportsDocumentHighlight())
        assertTrue(fullCaps.supportsSelectionRange())
        assertTrue(fullCaps.supportsDocumentLink())
        assertTrue(fullCaps.supportsDocumentColor())
        assertTrue(fullCaps.supportsTypeHierarchy())
        assertTrue(fullCaps.supportsFoldingRange())
        assertTrue(fullCaps.supportsCodeLens())
        assertTrue(fullCaps.supportsOnTypeFormatting())
        assertTrue(fullCaps.hasAnySymbolAction())
    }

    @Test
    fun `extracts identifier under cursor correctly`() {
        val buffer = TextBuffer("val myCustomVariable = 42\nfun calculateTotal(amount: Int) {}")

        // In the middle of 'myCustomVariable' (line 0, col 8)
        val id1 = buffer.getIdentifierAt(0, 8)
        assertEquals("myCustomVariable", id1)

        // At the start of 'calculateTotal' (line 1, col 4)
        val id2 = buffer.getIdentifierAt(1, 4)
        assertEquals("calculateTotal", id2)

        // On whitespace or operator
        val idWhitespace = buffer.getIdentifierAt(0, 3) // space after 'val'
        assertNull(idWhitespace)

        // Out of bounds
        assertNull(buffer.getIdentifierAt(99, 0))
    }

    @Test
    fun `location key collapses the same destination across navigation requests`() {
        val range = Range(Position(3, 4), Position(3, 9))
        val fromDefinition = LspNavTarget("file:///project/Foo.kt", range, File("/project/Foo.kt"))
        val fromDeclaration = LspNavTarget(
            "file:///project/Foo.kt?declaration",
            range,
            File("/project/Foo.kt")
        )

        assertEquals(fromDefinition.locationKey, fromDeclaration.locationKey)
        assertNotEquals(
            fromDefinition.locationKey,
            fromDefinition.copy(range = Range(Position(4, 4), Position(4, 9))).locationKey
        )
        assertNotEquals(
            fromDefinition.locationKey,
            fromDefinition.copy(file = File("/project/Bar.kt")).locationKey
        )
    }

    @Test
    fun `EditorNavigationCoordinator dispatches navigation targets`() {
        var receivedTarget: NavigationTarget? = null
        EditorNavigationCoordinator.navigateTo = { target ->
            receivedTarget = target
        }

        val testFile = File("/tmp/Test.kt")
        val dispatched = EditorNavigationCoordinator.navigate(
            NavigationTarget(
                file = testFile,
                startLine = 10,
                startColumn = 4,
                endLine = 10,
                endColumn = 18
            )
        )

        assertTrue(dispatched)
        assertNotNull(receivedTarget)
        assertEquals(testFile, receivedTarget?.file)
        assertEquals(10, receivedTarget?.startLine)
        assertEquals(4, receivedTarget?.startColumn)

        EditorNavigationCoordinator.navigateTo = null
        assertFalse(EditorNavigationCoordinator.navigate(NavigationTarget(testFile, 0, 0)))
    }

    @Test
    fun `decodeSemanticTokens decodes delta encoded 5-tuples correctly`() {
        // [deltaLine, deltaStartChar, length, tokenTypeIdx, tokenModifiersBitmask]
        // Token 1: line 2, col 4, len 5, type 1 ("class"), modifier bit 0 ("declaration")
        // Token 2: same line (+0), col +7 (=11), len 8, type 11 ("function"), modifier bit 1 ("definition")
        val data = listOf(
            2, 4, 5, 1, 1,
            0, 7, 8, 11, 2
        )
        val decoded = LspNavigationService.decodeSemanticTokens(
            data,
            LspNavigationService.SEMANTIC_TOKEN_TYPES,
            LspNavigationService.SEMANTIC_TOKEN_MODIFIERS
        )

        assertEquals(2, decoded.size)
        assertEquals(2, decoded[0].line)
        assertEquals(4, decoded[0].startChar)
        assertEquals(5, decoded[0].length)
        assertEquals("class", decoded[0].tokenType)
        assertEquals(listOf("declaration"), decoded[0].tokenModifiers)

        assertEquals(2, decoded[1].line)
        assertEquals(11, decoded[1].startChar)
        assertEquals(8, decoded[1].length)
        assertEquals("function", decoded[1].tokenType)
        assertEquals(listOf("definition"), decoded[1].tokenModifiers)
    }

    @Test
    fun `findEnclosingSymbolPath resolves hierarchical nesting`() {
        val methodSym = LspDocumentSymbolItem(
            name = "doWork",
            detail = "() -> Unit",
            kind = org.eclipse.lsp4j.SymbolKind.Method,
            range = Range(Position(10, 4), Position(25, 5)),
            selectionRange = Range(Position(10, 8), Position(10, 14))
        )
        val classSym = LspDocumentSymbolItem(
            name = "WorkerClass",
            detail = null,
            kind = org.eclipse.lsp4j.SymbolKind.Class,
            range = Range(Position(5, 0), Position(30, 1)),
            selectionRange = Range(Position(5, 6), Position(5, 17)),
            children = listOf(methodSym)
        )

        // Inside method
        val path1 = org.cosmicide.ui.editor.findEnclosingSymbolPath(listOf(classSym), 15, 10)
        assertEquals(2, path1.size)
        assertEquals("WorkerClass", path1[0].name)
        assertEquals("doWork", path1[1].name)

        // Inside class but before method
        val path2 = org.cosmicide.ui.editor.findEnclosingSymbolPath(listOf(classSym), 7, 2)
        assertEquals(1, path2.size)
        assertEquals("WorkerClass", path2[0].name)

        // Outside class
        val path3 = org.cosmicide.ui.editor.findEnclosingSymbolPath(listOf(classSym), 2, 0)
        assertTrue(path3.isEmpty())
    }

    @Test
    fun `applyTextEdits applies multiple edits correctly from end to start`() {
        val buffer = TextBuffer("val a = 1\nval b = 2\nval c = 3")
        // Edit 1: change "val a = 1" to "val a = 10" (line 0, col 8..9 -> "10")
        // Edit 2: change "val c = 3" to "val c = 300" (line 2, col 8..9 -> "300")
        val edits = listOf(
            TextEdit(Range(Position(0, 8), Position(0, 9)), "10"),
            TextEdit(Range(Position(2, 8), Position(2, 9)), "300")
        )
        LspNavigationService.applyTextEdits(buffer, edits)
        assertEquals("val a = 10\nval b = 2\nval c = 300", buffer.getText())
    }

    @Test
    fun `applyTextEdits applies range insertion and replacement`() {
        val buffer = TextBuffer("hello world")
        val edits = listOf(
            TextEdit(Range(Position(0, 5), Position(0, 5)), ","),
            TextEdit(Range(Position(0, 6), Position(0, 11)), "universe")
        )
        LspNavigationService.applyTextEdits(buffer, edits)
        assertEquals("hello, universe", buffer.getText())
    }

    @Test
    fun `isPositionInRange checks inclusion correctly`() {
        val range = Range(Position(5, 4), Position(5, 12))
        assertTrue(LspNavigationService.isPositionInRange(5, 4, range))
        assertTrue(LspNavigationService.isPositionInRange(5, 8, range))
        assertTrue(LspNavigationService.isPositionInRange(5, 12, range))
        assertFalse(LspNavigationService.isPositionInRange(5, 3, range))
        assertFalse(LspNavigationService.isPositionInRange(5, 13, range))
        assertFalse(LspNavigationService.isPositionInRange(4, 8, range))
        assertFalse(LspNavigationService.isPositionInRange(6, 8, range))
    }
}
