// Copyright (c) 2026 Shardul Vikram Singh
// Originally from https://github.com/shardulvs/pdfinspector-android (MIT)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: MIT

package sk.pdf.app.elementeditor.engine

import com.tom_roush.pdfbox.pdmodel.font.PDFont

enum class NodeKind { GROUP, TEXT, PATH, IMAGE }

// One node in the inspector tree, mapped to a contiguous run of content-stream
// tokens [startIndex, endIndex] so it can be highlighted, deleted, or rewritten.
// ctm is the CTM active at the node, used to map page-space edits into the local
// matrix of a q/cm/Q wrapper; font is the run's font, used to re-encode text.
class DrawNode(
    val id: Int,
    val kind: NodeKind,
    val label: String,
    val detail: String,
    val startIndex: Int,
    val endIndex: Int,
    val bounds: Bounds?,
    val colorArgb: Int?,
    val raw: String,
    val children: List<DrawNode>,
    val text: String? = null,
    val ctm: Affine? = null,
    val font: PDFont? = null,
    val fontResourceName: String? = null,
    val fontSize: Float = 0f,
    val colorSpace: String? = null,
    // A text run with glyphs that could not be turned into Unicode (no usable
    // ToUnicode map), so its text cannot be trusted for re-typing.
    val undecoded: Boolean = false,
    // The element's true outline (rotated with it), in PDF user space. bounds is only its
    // axis-aligned hull. Null for groups and text runs.
    val frame: OBox? = null,
)

class ParsedPage(
    val tokens: List<Any>,
    val root: DrawNode,
    val leaves: List<DrawNode>,
)

fun findNode(node: DrawNode, id: Int?): DrawNode? {
    if (id == null) return null
    if (node.id == id) return node
    for (c in node.children) findNode(c, id)?.let { return it }
    return null
}

fun collectGroupIds(node: DrawNode, into: MutableSet<Int> = HashSet()): Set<Int> {
    if (node.kind == NodeKind.GROUP) into.add(node.id)
    for (c in node.children) collectGroupIds(c, into)
    return into
}

// The group directly containing the node with this id, or null for top-level
// nodes / unknown ids.
fun findParent(node: DrawNode, id: Int): DrawNode? {
    for (c in node.children) {
        if (c.id == id) return node
        findParent(c, id)?.let { return it }
    }
    return null
}
