// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Bottom navigation tabs - Home, Tools, Recent, Files (Settings is in top bar).
 */
enum class BottomNavTab(
    val route: String,
    val title: String,
    val icon: ImageVector
) {
    HOME("home", "Home", Icons.Default.Home),
    TOOLS("tools", "Tools", Icons.Default.Build),
    RECENT("recent", "Recent", Icons.Default.History),
    FILES("files", "Files", Icons.Default.Folder)
}

/**
 * Sealed class representing all navigation destinations in the app.
 * Each screen has a unique route string for navigation.
 */
sealed class Screen(val route: String) {
    // Main tabs
    object Home : Screen("home")
    object Tools : Screen("tools")
    object Recent : Screen("recent")
    object Files : Screen("files")
    object Settings : Screen("settings")

    // PDF Viewer (native/AndroidX viewer - primary route)
    object PdfViewer : Screen("pdf_viewer?uri={uri}&name={name}") {
        fun createRoute(uri: String, name: String): String {
            return "pdf_viewer?uri=$uri&name=$name"
        }
    }

    // PDF Viewer Legacy (full-featured viewer with annotations)
    // unused - routes merged into PdfViewer
    object PdfViewerLegacy : Screen("pdf_viewer_legacy?uri={uri}&name={name}") {
        fun createRoute(uri: String, name: String = "PDF Document"): String {
            return "pdf_viewer_legacy?uri=$uri&name=$name"
        }
    }

    // PDF Tools
    object Merge : Screen("merge")
    object Split : Screen("split")
    object Compress : Screen("compress")
    object Convert : Screen("convert")
    object PdfToImage : Screen("pdf_to_image")
    object Extract : Screen("extract")
    object Rotate : Screen("rotate")
    object Security : Screen("security")
    object Metadata : Screen("metadata")
    object PdfInspector : Screen("pdf_inspector")
    object FillSign : Screen("fill_sign")
    object Compare : Screen("compare")
    object Batch : Screen("batch")
    object PageNumber : Screen("page_number")
    object Organize : Screen("organize")
    object Reorder : Screen("reorder")
    object Unlock : Screen("unlock")
    object Encrypt : Screen("encrypt")
    object Repair : Screen("repair")
    object HtmlToPdf : Screen("html_to_pdf")
    object ExtractText : Screen("extract_text")
    object Watermark : Screen("watermark")
    object Flatten : Screen("flatten")
    object Crop : Screen("crop")
    object TonerSaver : Screen("toner_saver")
    object Bookmarks : Screen("bookmarks")
    object RemoveJs : Screen("remove_js")
    object JsView : Screen("js_view")
    object JsEdit : Screen("js_edit")
    object JsAdd : Screen("js_add")
    object JsDebug : Screen("js_debug")
    object Sanitize : Screen("sanitize")
    object SignPdf : Screen("sign_pdf")
    object Signatures : Screen("signatures")
    object FillForms : Screen("fill_forms")
    object CreateForm : Screen("create_form")
    object Annotate : Screen("annotate")
    object ElementEditor : Screen("element_editor")
    // The element editor opened with the Redact tool already armed.
    object Redact : Screen("redact")
    // Variant that opens directly with a file already loaded (e.g. from the
    // PDF viewer's "Edit elements" menu item), mirroring the PdfViewer pattern.
    object ElementEditorFile : Screen("element_editor_file?uri={uri}&name={name}") {
        fun createRoute(uri: String, name: String): String {
            return "element_editor_file?uri=$uri&name=$name"
        }
    }
    object DocToPdf : Screen("doc_to_pdf")
    object BlankPdf : Screen("blank_pdf")
    object PdfToWord : Screen("pdf_to_word")
    object DocViewer : Screen("doc_viewer?uri={uri}&name={name}") {
        fun createRoute(uri: String, name: String): String {
            return "doc_viewer?uri=$uri&name=$name"
        }
    }
    object PrintStudio : Screen("print_studio")
    object ImageTools : Screen("image_tools?operation={operation}") {
        fun createRoute(operation: String = "resize"): String {
            return "image_tools?operation=$operation"
        }
    }

    companion object {
        /**
         * Returns the Screen object for a given tool ID.
         * Used to navigate from ToolsScreen tool cards.
         */
        fun fromToolId(toolId: String): Screen {
            return when (toolId) {
                "merge" -> Merge
                "split" -> Split
                "compress" -> Compress
                "image_to_pdf" -> Convert
                "pdf_to_image" -> PdfToImage
                "reorder" -> Reorder
                "delete_pages" -> Organize
                "rotate" -> Rotate
                "crop" -> Crop
                "toner_saver" -> TonerSaver
                "edit_bookmarks" -> Bookmarks
                "extract" -> Extract
                "html_to_pdf" -> HtmlToPdf
                "doc_to_pdf" -> DocToPdf
                "blank_pdf" -> BlankPdf
                "pdf_to_word" -> PdfToWord
                "extract_text" -> ExtractText
                "lock" -> Security
                "unlock" -> Unlock
                "encrypt" -> Encrypt
                "watermark" -> Watermark
                "sign" -> SignPdf
                "signatures" -> Signatures
                "image_compress" -> ImageTools
                "image_resize" -> ImageTools
                "image_convert" -> ImageTools
                "image_metadata" -> ImageTools
                "page_numbers" -> PageNumber
                "metadata" -> Metadata
                "pdf_inspector" -> PdfInspector
                "fill_sign" -> FillSign
                "compare" -> Compare
                "batch" -> Batch
                "flatten" -> Flatten
                "remove_js" -> RemoveJs
                "js_view" -> JsView
                "js_edit" -> JsEdit
                "js_add" -> JsAdd
                "js_debug" -> JsDebug
                "sanitize" -> Sanitize
                "annotate" -> Annotate
                "fill_forms" -> FillForms
                "create_form" -> CreateForm
                "repair" -> Repair
                "print_studio" -> PrintStudio
                "print_imposition" -> PrintStudio
                "element_editor" -> ElementEditor
                "redact" -> Redact
                else -> Tools
            }
        }

        /**
         * Returns the route string for a given tool ID.
         * Used for navigation with parameters (e.g., image tools with operation).
         */
        fun getRouteForToolId(toolId: String): String {
            return when (toolId) {
                "image_compress" -> ImageTools.createRoute("compress")
                "image_resize" -> ImageTools.createRoute("resize")
                "image_convert" -> ImageTools.createRoute("convert")
                "image_metadata" -> ImageTools.createRoute("strip_metadata")
                else -> fromToolId(toolId).route
            }
        }

        /**
         * Returns the Screen object for a given feature title.
         * Used for legacy HomeScreen compatibility.
         */
        fun fromFeatureTitle(title: String): Screen {
            return when (title) {
                "Merge PDFs" -> Merge
                "Split PDF" -> Split
                "Compress PDF" -> Compress
                "Images to PDF" -> Convert
                "PDF to Images" -> PdfToImage
                "Extract Pages" -> Extract
                "Rotate Pages" -> Rotate
                "Add Security" -> Security
                "View Metadata" -> Metadata
                "Page Numbers" -> PageNumber
                "Organize Pages" -> Organize
                "Unlock PDF" -> Unlock
                "Encrypt PDF" -> Encrypt
                "Repair PDF" -> Repair
                "HTML to PDF" -> HtmlToPdf
                "Doc to PDF", "Create PDF" -> DocToPdf
                "Blank PDF", "Create blank PDF" -> BlankPdf
                "PDF to Word" -> PdfToWord
                "View Document" -> DocViewer
                "Extract Text" -> ExtractText
                "Add Watermark" -> Watermark
                "Flatten PDF" -> Flatten
                "Remove JavaScript" -> RemoveJs
                "Clean before sharing" -> Sanitize
                "Sign PDF" -> SignPdf
                "Signatures" -> Signatures
                "Fill Forms" -> FillForms
                "Create Form" -> CreateForm
                "Annotate PDF" -> Annotate
                "Print Studio" -> PrintStudio
                "Print & Imposition" -> PrintStudio
                "Element Editor", "Edit PDF", "Upraviť PDF" -> ElementEditor
                "Redact" -> Redact
                "Image Tools" -> ImageTools
                else -> Tools
            }
        }
    }
}