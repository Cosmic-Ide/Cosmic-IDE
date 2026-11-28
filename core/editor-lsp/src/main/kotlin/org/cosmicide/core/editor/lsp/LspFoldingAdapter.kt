package org.cosmicide.core.editor.lsp

import org.cosmicide.core.editor.folding.FoldRegion
import org.cosmicide.core.editor.folding.FoldingModel
import org.eclipse.lsp4j.FoldingRange

/**
 * Maps LSP FoldingRanges to Compose FoldRegions on the editor's FoldingModel.
 */
object LspFoldingAdapter {

    fun applyFoldingRanges(ranges: List<FoldingRange>, foldingModel: FoldingModel) {
        val regions = ranges.mapNotNull { range ->
            val start = range.startLine
            val end = range.endLine
            if (end > start) {
                FoldRegion(startLine = start, endLine = end)
            } else null
        }
        foldingModel.setRegions(regions)
    }
}
