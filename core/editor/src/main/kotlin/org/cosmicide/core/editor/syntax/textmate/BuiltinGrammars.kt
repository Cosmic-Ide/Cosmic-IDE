/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.syntax.textmate

/**
 * High-performance built-in TextMate grammars for common programming languages.
 *
 * Pre-constructed in memory for instantaneous zero-I/O initialization.
 */
object BuiltinGrammars {

    val PYTHON = TextMateGrammar(
        scopeName = "source.python",
        fileTypes = listOf("py", "pyw"),
        patterns = listOf(
            GrammarRule(
                name = "comment.line.number-sign.python",
                match = "#.*$"
            ),
            GrammarRule(
                name = "comment.block.python",
                match = "\"\"\"(?:\\\\.|[^\"])*\"\"\""
            ),
            GrammarRule(
                name = "comment.block.python",
                match = "'''(?:\\\\.|[^'])*'''"
            ),
            GrammarRule(
                name = "comment.block.python",
                begin = "\"\"\"",
                end = "\"\"\"",
                contentName = "comment.block.python"
            ),
            GrammarRule(
                name = "comment.block.python",
                begin = "'''",
                end = "'''",
                contentName = "comment.block.python"
            ),
            GrammarRule(
                name = "string.quoted.double.single-line.python",
                match = "\"(?:\\\\.|[^\"\\\\])*\""
            ),
            GrammarRule(
                name = "string.quoted.single.single-line.python",
                match = "'(?:\\\\.|[^'\\\\])*'"
            ),
            GrammarRule(
                name = "meta.decorator.python",
                match = "@[a-zA-Z_][a-zA-Z0-9_.]*"
            ),
            GrammarRule(
                name = "constant.numeric.python",
                match = "\\b(?:0[xX][0-9a-fA-F_]+|0[bB][01_]+|0[oO][0-7_]+|\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?j?)\\b"
            ),
            GrammarRule(
                name = "keyword.control.python",
                match = "\\b(?:and|as|assert|async|await|break|case|class|continue|def|del|elif|else|except|finally|for|from|global|if|import|in|is|lambda|match|nonlocal|not|or|pass|raise|return|try|while|with|yield)\\b"
            ),
            GrammarRule(
                name = "constant.language.python",
                match = "\\b(?:True|False|None)\\b"
            ),
            GrammarRule(
                name = "storage.type.python",
                match = "\\b(?:self|cls|int|float|str|bool|list|dict|set|tuple|bytes|object|type)\\b"
            ),
            GrammarRule(
                name = "entity.name.type.class.python",
                match = "\\b[A-Z][a-zA-Z0-9_]*\\b"
            ),
            GrammarRule(
                name = "entity.name.function.python",
                match = "\\b([a-zA-Z_][a-zA-Z0-9_]*)(?=\\s*\\()",
                captures = mapOf(1 to "entity.name.function.python")
            )
        )
    )

    val JAVA = TextMateGrammar(
        scopeName = "source.java",
        fileTypes = listOf("java"),
        patterns = listOf(
            GrammarRule(
                name = "comment.line.double-slash.java",
                match = "//.*$"
            ),
            GrammarRule(
                name = "comment.block.java",
                match = "/\\*.*?\\*/"
            ),
            GrammarRule(
                name = "comment.block.java",
                begin = "/\\*",
                end = "\\*/",
                contentName = "comment.block.java"
            ),
            GrammarRule(
                name = "string.quoted.double.java",
                match = "\"(?:\\\\.|[^\"\\\\])*\""
            ),
            GrammarRule(
                name = "string.quoted.single.java",
                match = "'(?:\\\\.|[^'\\\\])*'"
            ),
            GrammarRule(
                name = "meta.decorator.java",
                match = "@[a-zA-Z_][a-zA-Z0-9_]*"
            ),
            GrammarRule(
                name = "constant.numeric.java",
                match = "\\b(?:0[xX][0-9a-fA-F_]+|0[bB][01_]+|\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?[fFdDlL]?)\\b"
            ),
            GrammarRule(
                name = "keyword.control.java",
                match = "\\b(?:abstract|assert|break|case|catch|class|const|continue|default|do|else|enum|extends|final|finally|for|goto|if|implements|import|instanceof|interface|native|new|package|private|protected|public|record|return|sealed|static|strictfp|super|switch|synchronized|this|throw|throws|transient|try|volatile|while|yield)\\b"
            ),
            GrammarRule(
                name = "constant.language.java",
                match = "\\b(?:true|false|null)\\b"
            ),
            GrammarRule(
                name = "storage.type.java",
                match = "\\b(?:boolean|byte|char|double|float|int|long|short|void|var)\\b"
            ),
            GrammarRule(
                name = "entity.name.type.class.java",
                match = "\\b[A-Z][a-zA-Z0-9_]*\\b"
            ),
            GrammarRule(
                name = "entity.name.function.java",
                match = "\\b([a-zA-Z_][a-zA-Z0-9_]*)(?=\\s*\\()",
                captures = mapOf(1 to "entity.name.function.java")
            )
        )
    )

    val KOTLIN = TextMateGrammar(
        scopeName = "source.kotlin",
        fileTypes = listOf("kt", "kts"),
        patterns = listOf(
            GrammarRule(
                name = "comment.line.double-slash.kotlin",
                match = "//.*$"
            ),
            GrammarRule(
                name = "comment.block.kotlin",
                begin = "/\\*",
                end = "\\*/",
                contentName = "comment.block.kotlin"
            ),
            GrammarRule(
                name = "string.quoted.triple.kotlin",
                begin = "\"\"\"",
                end = "\"\"\"",
                contentName = "string.quoted.triple.kotlin"
            ),
            GrammarRule(
                name = "string.quoted.double.kotlin",
                match = "\"(?:\\\\.|[^\"\\\\])*\""
            ),
            GrammarRule(
                name = "string.quoted.single.kotlin",
                match = "'(?:\\\\.|[^'\\\\])*'"
            ),
            GrammarRule(
                name = "meta.decorator.kotlin",
                match = "@[a-zA-Z_][a-zA-Z0-9_]*"
            ),
            GrammarRule(
                name = "constant.numeric.kotlin",
                match = "\\b(?:0[xX][0-9a-fA-F_]+|0[bB][01_]+|\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?[fFL]?)\\b"
            ),
            GrammarRule(
                name = "keyword.control.kotlin",
                match = "\\b(?:val|var|fun|class|object|interface|enum|if|else|when|for|while|do|return|break|continue|package|import|public|private|protected|internal|open|override|abstract|final|data|sealed|inline|is|as|in|by|typealias|companion|constructor|init|suspend|operator|infix|reified|tailrec|external|annotation|const|lateinit|vararg|crossinline|noinline|out|try|catch|finally|throw)\\b"
            ),
            GrammarRule(
                name = "constant.language.kotlin",
                match = "\\b(?:true|false|null|this|super|it)\\b"
            ),
            GrammarRule(
                name = "entity.name.type.class.kotlin",
                match = "\\b[A-Z][a-zA-Z0-9_]*\\b"
            ),
            GrammarRule(
                name = "entity.name.function.kotlin",
                match = "\\b([a-zA-Z_][a-zA-Z0-9_]*)(?=\\s*\\()",
                captures = mapOf(1 to "entity.name.function.kotlin")
            )
        )
    )

    val RUST = TextMateGrammar(
        scopeName = "source.rust",
        fileTypes = listOf("rs"),
        patterns = listOf(
            GrammarRule(
                name = "comment.line.double-slash.rust",
                match = "//.*$"
            ),
            GrammarRule(
                name = "comment.block.rust",
                begin = "/\\*",
                end = "\\*/",
                contentName = "comment.block.rust"
            ),
            GrammarRule(
                name = "string.quoted.double.rust",
                match = "\"(?:\\\\.|[^\"\\\\])*\""
            ),
            GrammarRule(
                name = "string.quoted.single.rust",
                match = "'(?:\\\\.|[^'\\\\])'"
            ),
            GrammarRule(
                name = "meta.decorator.rust",
                match = "#!?\\[[^\\]]+\\]"
            ),
            GrammarRule(
                name = "constant.numeric.rust",
                match = "\\b(?:0[xX][0-9a-fA-F_]+|0[bB][01_]+|0[oO][0-7_]+|\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?(?:[iu](?:8|16|32|64|128|size)|f32|f64)?)\\b"
            ),
            GrammarRule(
                name = "keyword.control.rust",
                match = "\\b(?:as|async|await|break|const|continue|crate|dyn|else|enum|extern|fn|for|if|impl|in|let|loop|match|mod|move|mut|pub|ref|return|self|Self|static|struct|super|trait|type|union|unsafe|use|where|while)\\b"
            ),
            GrammarRule(
                name = "constant.language.rust",
                match = "\\b(?:true|false|Some|None|Ok|Err)\\b"
            ),
            GrammarRule(
                name = "storage.type.rust",
                match = "\\b(?:bool|char|i8|i16|i32|i64|i128|isize|u8|u16|u32|u64|u128|usize|f32|f64|str|String|Vec|Option|Result)\\b"
            ),
            GrammarRule(
                name = "entity.name.function.rust",
                match = "\\b([a-zA-Z_][a-zA-Z0-9_]*)(?=\\s*\\()",
                captures = mapOf(1 to "entity.name.function.rust")
            )
        )
    )

    val CPP = TextMateGrammar(
        scopeName = "source.cpp",
        fileTypes = listOf("c", "h", "cpp", "cc", "cxx", "hpp"),
        patterns = listOf(
            GrammarRule(
                name = "comment.line.double-slash.cpp",
                match = "//.*$"
            ),
            GrammarRule(
                name = "comment.block.cpp",
                begin = "/\\*",
                end = "\\*/",
                contentName = "comment.block.cpp"
            ),
            GrammarRule(
                name = "meta.preprocessor.cpp",
                match = "#\\s*(?:include|define|undef|ifdef|ifndef|if|elif|else|endif|pragma|line|error)\\b.*$"
            ),
            GrammarRule(
                name = "string.quoted.double.cpp",
                match = "\"(?:\\\\.|[^\"\\\\])*\""
            ),
            GrammarRule(
                name = "string.quoted.single.cpp",
                match = "'(?:\\\\.|[^'\\\\])*'"
            ),
            GrammarRule(
                name = "constant.numeric.cpp",
                match = "\\b(?:0[xX][0-9a-fA-F_]+|0[bB][01_]+|\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?[fFlLuU]*)\\b"
            ),
            GrammarRule(
                name = "keyword.control.cpp",
                match = "\\b(?:auto|break|case|catch|class|const|constexpr|continue|default|delete|do|else|enum|explicit|extern|for|friend|goto|if|inline|mutable|namespace|new|noexcept|operator|override|private|protected|public|register|return|sizeof|static|struct|switch|template|this|throw|try|typedef|typename|union|using|virtual|volatile|while)\\b"
            ),
            GrammarRule(
                name = "constant.language.cpp",
                match = "\\b(?:true|false|nullptr|NULL)\\b"
            ),
            GrammarRule(
                name = "storage.type.cpp",
                match = "\\b(?:bool|char|char16_t|char32_t|wchar_t|double|float|int|long|short|signed|unsigned|void)\\b"
            ),
            GrammarRule(
                name = "entity.name.function.cpp",
                match = "\\b([a-zA-Z_][a-zA-Z0-9_]*)(?=\\s*\\()",
                captures = mapOf(1 to "entity.name.function.cpp")
            )
        )
    )

    val JAVASCRIPT = TextMateGrammar(
        scopeName = "source.js",
        fileTypes = listOf("js", "jsx", "ts", "tsx"),
        patterns = listOf(
            GrammarRule(
                name = "comment.line.double-slash.js",
                match = "//.*$"
            ),
            GrammarRule(
                name = "comment.block.js",
                begin = "/\\*",
                end = "\\*/",
                contentName = "comment.block.js"
            ),
            GrammarRule(
                name = "string.quoted.template.js",
                begin = "`",
                end = "`",
                contentName = "string.quoted.template.js"
            ),
            GrammarRule(
                name = "string.quoted.double.js",
                match = "\"(?:\\\\.|[^\"\\\\])*\""
            ),
            GrammarRule(
                name = "string.quoted.single.js",
                match = "'(?:\\\\.|[^'\\\\])*'"
            ),
            GrammarRule(
                name = "constant.numeric.js",
                match = "\\b(?:0[xX][0-9a-fA-F_]+|0[bB][01_]+|0[oO][0-7_]+|\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?n?)\\b"
            ),
            GrammarRule(
                name = "keyword.control.js",
                match = "\\b(?:async|await|break|case|catch|class|const|continue|debugger|default|delete|do|else|export|extends|finally|for|function|if|import|in|instanceof|let|new|of|return|static|super|switch|this|throw|try|typeof|var|void|while|with|yield)\\b"
            ),
            GrammarRule(
                name = "constant.language.js",
                match = "\\b(?:true|false|null|undefined|NaN|Infinity)\\b"
            ),
            GrammarRule(
                name = "storage.type.ts",
                match = "\\b(?:any|boolean|number|string|symbol|void|never|unknown|interface|type|enum|implements|declare|namespace)\\b"
            ),
            GrammarRule(
                name = "entity.name.function.js",
                match = "\\b([a-zA-Z_$][a-zA-Z0-9_$]*)(?=\\s*\\()",
                captures = mapOf(1 to "entity.name.function.js")
            )
        )
    )

    val JSON = TextMateGrammar(
        scopeName = "source.json",
        fileTypes = listOf("json"),
        patterns = listOf(
            GrammarRule(
                name = "string.quoted.double.json",
                match = "\"(?:\\\\.|[^\"\\\\])*\""
            ),
            GrammarRule(
                name = "constant.numeric.json",
                match = "-?\\b\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?\\b"
            ),
            GrammarRule(
                name = "constant.language.json",
                match = "\\b(?:true|false|null)\\b"
            )
        )
    )

    val LUA = TextMateGrammar(
        scopeName = "source.lua",
        fileTypes = listOf("lua"),
        patterns = listOf(
            GrammarRule(
                name = "comment.block.lua",
                match = "--\\[\\[.*?\\]\\]"
            ),
            GrammarRule(
                name = "comment.block.lua",
                begin = "--\\[\\[",
                end = "\\]\\]",
                contentName = "comment.block.lua"
            ),
            GrammarRule(
                name = "comment.line.double-dash.lua",
                match = "--.*$"
            ),
            GrammarRule(
                name = "string.quoted.block.lua",
                begin = "\\[\\[",
                end = "\\]\\]",
                contentName = "string.quoted.block.lua"
            ),
            GrammarRule(
                name = "string.quoted.double.lua",
                match = "\"(?:\\\\.|[^\"\\\\])*\""
            ),
            GrammarRule(
                name = "string.quoted.single.lua",
                match = "'(?:\\\\.|[^'\\\\])*'"
            ),
            GrammarRule(
                name = "constant.numeric.lua",
                match = "\\b(?:0[xX][0-9a-fA-F]+|\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?)\\b"
            ),
            GrammarRule(
                name = "keyword.control.lua",
                match = "\\b(?:and|break|do|else|elseif|end|false|for|function|goto|if|in|local|nil|not|or|repeat|return|then|true|until|while)\\b"
            ),
            GrammarRule(
                name = "constant.language.lua",
                match = "\\b(?:true|false|nil)\\b"
            ),
            GrammarRule(
                name = "storage.type.lua",
                match = "\\b(?:self|string|number|boolean|table|thread|userdata)\\b"
            ),
            GrammarRule(
                name = "entity.name.function.lua",
                match = "\\b([a-zA-Z_][a-zA-Z0-9_]*)(?=\\s*\\()",
                captures = mapOf(1 to "entity.name.function.lua")
            )
        )
    )

    val SHELL = TextMateGrammar(
        scopeName = "source.shell",
        fileTypes = listOf("sh", "bash", "zsh"),
        patterns = listOf(
            GrammarRule(
                name = "comment.line.number-sign.shell",
                match = "#.*$"
            ),
            GrammarRule(
                name = "string.quoted.double.shell",
                match = "\"(?:\\\\.|[^\"\\\\])*\""
            ),
            GrammarRule(
                name = "string.quoted.single.shell",
                match = "'[^']*'"
            ),
            GrammarRule(
                name = "variable.other.normal.shell",
                match = "\\$[a-zA-Z_][a-zA-Z0-9_]*|\\$\\{[^}]+\\}"
            ),
            GrammarRule(
                name = "keyword.control.shell",
                match = "\\b(?:if|then|else|elif|fi|case|esac|for|while|until|do|done|in|function|select|return|exit|local|export|source|alias)\\b"
            ),
            GrammarRule(
                name = "entity.name.function.shell",
                match = "\\b([a-zA-Z_][a-zA-Z0-9_]*)(?=\\s*\\(\\))",
                captures = mapOf(1 to "entity.name.function.shell")
            )
        )
    )

    val ALL = listOf(
        PYTHON,
        JAVA,
        KOTLIN,
        RUST,
        CPP,
        JAVASCRIPT,
        JSON,
        LUA,
        SHELL
    )
}
