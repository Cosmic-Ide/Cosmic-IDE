/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomTabUtilTest {

    @Test
    fun `allows valid http and https URLs`() {
        assertTrue(CustomTabUtil.isAllowedExternalUrl("https://cosmicide.dev/plugins"))
        assertTrue(CustomTabUtil.isAllowedExternalUrl("http://example.com/docs?q=1"))
        assertTrue(CustomTabUtil.isAllowedExternalUrl("  HTTPS://GitHub.com/Cosmic-IDE/Cosmic-IDE  "))
    }

    @Test
    fun `rejects non-web schemes, missing hosts, and malformed URLs`() {
        val rejected = listOf(
            "",
            "   ",
            "file:///etc/passwd",
            "content://org.cosmicide.documents/root",
            "javascript:alert(1)",
            "intent://scan/#Intent;scheme=zxing;end",
            "https://",
            "not a url at all"
        )
        rejected.forEach { url ->
            assertFalse("Expected rejection for: $url", CustomTabUtil.isAllowedExternalUrl(url))
        }
    }
}
