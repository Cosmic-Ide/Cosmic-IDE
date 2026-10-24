package org.cosmicide.editor.lsp

import io.github.rosemoe.sora.text.Content
import org.cosmicide.editor.navigation.EditorNavigationCoordinator
import org.cosmicide.editor.navigation.NavigationTarget
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.ServerCapabilities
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
        }

        assertTrue(fullCaps.supportsDefinition())
        assertTrue(fullCaps.supportsDeclaration())
        assertTrue(fullCaps.supportsImplementation())
        assertTrue(fullCaps.supportsTypeDefinition())
        assertTrue(fullCaps.supportsReferences())
        assertTrue(fullCaps.supportsRename())
        assertTrue(fullCaps.supportsCodeAction())
        assertTrue(fullCaps.supportsHover())
        assertTrue(fullCaps.hasAnySymbolAction())
    }

    @Test
    fun `extracts identifier under cursor correctly`() {
        val content = Content("val myCustomVariable = 42\nfun calculateTotal(amount: Int) {}")

        // In the middle of 'myCustomVariable' (line 0, col 8)
        val id1 = content.getIdentifierAt(0, 8)
        assertEquals("myCustomVariable", id1)

        // At the start of 'calculateTotal' (line 1, col 4)
        val id2 = content.getIdentifierAt(1, 4)
        assertEquals("calculateTotal", id2)

        // On whitespace or operator
        val idWhitespace = content.getIdentifierAt(0, 3) // space after 'val'
        assertNull(idWhitespace)

        // Out of bounds
        assertNull(content.getIdentifierAt(99, 0))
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
}
