/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class McpOAuthTest {

    @Test
    fun `PKCE S256 challenge matches RFC 7636 test vector`() {
        // RFC 7636 Appendix B test vector
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expectedChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        assertEquals(expectedChallenge, McpOAuthManager.computeS256Challenge(verifier))
    }

    @Test
    fun `generateCodeVerifier produces unique URL-safe strings`() {
        val a = McpOAuthManager.generateCodeVerifier()
        val b = McpOAuthManager.generateCodeVerifier()
        assertNotEquals(a, b)
        assertTrue(a.length >= 43)
        assertTrue(a.none { it == '=' || it == '+' || it == '/' })
    }

    @Test
    fun `extractResourceMetadataUrl parses RFC 9728 WWW-Authenticate header`() {
        val header = """Bearer error="invalid_token", resource_metadata="https://mcp.example.com/.well-known/oauth-protected-resource""""
        assertEquals(
            "https://mcp.example.com/.well-known/oauth-protected-resource",
            McpOAuthManager.extractResourceMetadataUrl(header)
        )
    }
}
