/*
 * Cosmic IDE - An Android-based extensible modern IDE
 * Copyright (C) 2026 Cosmic IDE Open Source Project
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp

import io.github.rosemoe.sora.text.Content
import org.eclipse.lsp4j.FoldingRangeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyntacticFoldingProviderTest {

    @Test
    fun testPythonImportsAndDocstrings() {
        val code = """
            |#!/usr/bin/env python
            |""${'"'}
            |Bottle is a fast micro-framework.
            |Line 2
            |""${'"'}
            |import sys
            |import os
            |from datetime import date
            |
            |# Comment 1
            |# Comment 2
            |# Comment 3
            |
            |def hello(name):
            |    print("Hello")
            |    return name
            |
            |class App:
            |    def run(self):
            |        pass
        """.trimMargin()

        val content = Content()
        content.insert(0, 0, code)

        val ranges = SyntacticFoldingProvider.computeFoldingRanges(content)
        assertTrue(ranges.isNotEmpty())

        val docstringRange =
            ranges.firstOrNull { it.kind == FoldingRangeKind.Comment && it.startLine == 1 }
        assertNotNull(docstringRange)
        assertEquals(4, docstringRange!!.endLine)

        val importRange = ranges.firstOrNull { it.kind == FoldingRangeKind.Imports }
        assertNotNull(importRange)
        assertEquals(5, importRange!!.startLine)
        assertEquals(7, importRange.endLine)

        val commentRange =
            ranges.firstOrNull { it.kind == FoldingRangeKind.Comment && it.startLine == 9 }
        assertNotNull(commentRange)
        assertEquals(11, commentRange!!.endLine)

        val funcRange =
            ranges.firstOrNull { it.kind == FoldingRangeKind.Region && it.startLine == 13 }
        assertNotNull(funcRange)
        assertEquals(15, funcRange!!.endLine)

        val classRange =
            ranges.firstOrNull { it.kind == FoldingRangeKind.Region && it.startLine == 17 }
        assertNotNull(classRange)
        assertEquals(19, classRange!!.endLine)
    }

    @Test
    fun testBraceBlocksAndJavaComments() {
        val code = """
            |package com.example;
            |
            |import java.util.List;
            |import java.util.Map;
            |
            |/*
            | * Multiline comment
            | */
            |public class Main {
            |    public static void main(String[] args) {
            |        System.out.println("Hello");
            |    }
            |}
        """.trimMargin()

        val content = Content()
        content.insert(0, 0, code)

        val ranges = SyntacticFoldingProvider.computeFoldingRanges(content)

        val importRange = ranges.firstOrNull { it.kind == FoldingRangeKind.Imports }
        assertNotNull(importRange)
        assertEquals(2, importRange!!.startLine)
        assertEquals(3, importRange.endLine)

        val commentRange = ranges.firstOrNull { it.kind == FoldingRangeKind.Comment }
        assertNotNull(commentRange)
        assertEquals(5, commentRange!!.startLine)
        assertEquals(7, commentRange.endLine)

        val classRange =
            ranges.firstOrNull { it.kind == FoldingRangeKind.Region && it.startLine == 8 }
        assertNotNull(classRange)
        assertEquals(12, classRange!!.endLine)
    }
}
