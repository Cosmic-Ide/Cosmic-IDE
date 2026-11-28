package org.cosmicide.core.editor.lsp

import org.eclipse.lsp4j.SignatureHelp

data class SignatureHelpInfo(
    val signatures: List<SignatureItem>,
    val activeSignature: Int,
    val activeParameter: Int
)

data class SignatureItem(
    val label: String,
    val documentation: String?,
    val parameters: List<ParameterItem>
)

data class ParameterItem(
    val label: String,
    val documentation: String?
)

object LspSignatureHelpAdapter {
    fun toSignatureHelpInfo(help: SignatureHelp): SignatureHelpInfo? {
        val sigs = help.signatures.orEmpty()
        if (sigs.isEmpty()) return null

        val items = sigs.map { sig ->
            val doc = when {
                sig.documentation == null -> null
                sig.documentation.isLeft -> sig.documentation.left
                sig.documentation.isRight -> sig.documentation.right?.value
                else -> null
            }
            val params = sig.parameters.orEmpty().map { param ->
                val pDoc = when {
                    param.documentation == null -> null
                    param.documentation.isLeft -> param.documentation.left
                    param.documentation.isRight -> param.documentation.right?.value
                    else -> null
                }
                val pLabel = when {
                    param.label == null -> ""
                    param.label.isLeft -> param.label.left.orEmpty()
                    param.label.isRight -> {
                        val tuple = param.label.right
                        val start = tuple?.first ?: 0
                        val end = tuple?.second ?: 0
                        if (start in 0..sig.label.length && end in 0..sig.label.length && start <= end) {
                            sig.label.substring(start, end)
                        } else ""
                    }
                    else -> ""
                }
                ParameterItem(label = pLabel, documentation = pDoc)
            }
            SignatureItem(
                label = sig.label.orEmpty(),
                documentation = doc,
                parameters = params
            )
        }

        return SignatureHelpInfo(
            signatures = items,
            activeSignature = (help.activeSignature ?: 0).coerceIn(0, (items.size - 1).coerceAtLeast(0)),
            activeParameter = (help.activeParameter ?: 0).coerceAtLeast(0)
        )
    }
}
