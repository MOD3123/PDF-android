// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.domain.imposition

import androidx.annotation.StringRes
import sk.pdf.app.R

/**
 * Standard paper sizes used for virtual sheet layout calculation.
 * Dimensions are stored in PDF points (1/72 inch).
 */
enum class PaperPreset(@StringRes val displayNameRes: Int, val widthPt: Float, val heightPt: Float) {
    A3(R.string.paper_a3, 841.89f, 1190.55f),
    A4(R.string.paper_a4, 595.28f, 841.89f),
    A5(R.string.paper_a5, 420.94f, 595.28f),
    LETTER(R.string.paper_letter, 612.00f, 792.00f),
    LEGAL(R.string.paper_legal, 612.00f, 1008.00f),
    TABLOID(R.string.paper_tabloid, 792.00f, 1224.00f),
    CUSTOM(R.string.paper_custom, 595.28f, 841.89f)
}

data class PaperSize(
    val preset: PaperPreset = PaperPreset.A4,
    val customWidthPt: Float = 595.28f,
    val customHeightPt: Float = 841.89f
) {
    fun width(isLandscape: Boolean): Float {
        val baseWidth = if (preset == PaperPreset.CUSTOM) customWidthPt else preset.widthPt
        val baseHeight = if (preset == PaperPreset.CUSTOM) customHeightPt else preset.heightPt
        return if (isLandscape) maxOf(baseWidth, baseHeight) else minOf(baseWidth, baseHeight)
    }

    fun height(isLandscape: Boolean): Float {
        val baseWidth = if (preset == PaperPreset.CUSTOM) customWidthPt else preset.widthPt
        val baseHeight = if (preset == PaperPreset.CUSTOM) customHeightPt else preset.heightPt
        return if (isLandscape) minOf(baseWidth, baseHeight) else maxOf(baseWidth, baseHeight)
    }

    companion object {
        fun mmToPoints(mm: Float): Float = mm * 72f / 25.4f
        fun pointsToMm(pt: Float): Float = pt * 25.4f / 72f
    }
}

enum class FitMode(@StringRes val displayNameRes: Int) {
    FIT(R.string.fit_fit),
    FILL(R.string.fit_fill),
    STRETCH(R.string.fit_stretch),
    CENTER(R.string.fit_center)
}

enum class BindingDirection(@StringRes val displayNameRes: Int, @StringRes val descRes: Int) {
    LEFT_WESTERN(R.string.bind_left_western, R.string.bind_left_western_desc),
    RIGHT_RTL(R.string.bind_right_rtl, R.string.bind_right_rtl_desc),
    TOP_CALENDAR(R.string.bind_top_calendar, R.string.bind_top_calendar_desc),
    BOTTOM_FLIPBOOK(R.string.bind_bottom_flipbook, R.string.bind_bottom_flipbook_desc)
}

enum class CardMode(@StringRes val displayNameRes: Int) {
    REPEAT(R.string.card_repeat),
    SEQUENTIAL(R.string.card_sequential),
    DUPLEX(R.string.card_duplex)
}

enum class BleedMethod(@StringRes val displayNameRes: Int) {
    EXTEND_EDGE(R.string.bleed_extend_edge),
    MIRROR_EDGE(R.string.bleed_mirror_edge),
    WHITE_BORDER(R.string.bleed_white_border)
}

enum class ImpositionToolMode(val displayName: String) {
    N_UP("N-Up Layout"),
    BOOKLET("Booklet (Saddle Stitch)"),
    CARDS("Cards & Flashcards"),
    CROP_RESIZE("Crop & Resize"),
    BLEED_GENERATOR("Bleed Generator"),
    REGISTRATION_MARKS("Registration & Marks"),
    ZINE("Zine Generator")
}

enum class ZineType(@StringRes val displayNameRes: Int, @StringRes val descRes: Int) {
    ONE_SHEET_8PAGE(R.string.zine_one_sheet_8page, R.string.zine_one_sheet_8page_desc),
    CUT_STACK_FOLD(R.string.zine_cut_stack_fold, R.string.zine_cut_stack_fold_desc)
}

/**
 * Bounds defining crop margins normalized from 0.0 to 1.0.
 */
data class NormalizedCropBox(
    val leftPct: Float = 0f,
    val topPct: Float = 0f,
    val rightPct: Float = 0f,
    val bottomPct: Float = 0f
)

/**
 * Representation of a single source page placed on a virtual target sheet.
 */
data class PagePlacement(
    val sourcePageIndex: Int, // -1 represents an automatically inserted blank page
    val xPt: Float,
    val yPt: Float,
    val widthPt: Float,
    val heightPt: Float,
    val rotationDegrees: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val cropBox: NormalizedCropBox? = null,
    val isFlippedHorizontally: Boolean = false,
    val isFlippedVertically: Boolean = false
)

/**
 * Representation of a virtual sheet containing multiple page placements.
 */
data class SheetLayout(
    val sheetIndex: Int,
    val widthPt: Float,
    val heightPt: Float,
    val marginTopPt: Float = 0f,
    val marginBottomPt: Float = 0f,
    val marginLeftPt: Float = 0f,
    val marginRightPt: Float = 0f,
    val gutterXPt: Float = 0f,
    val gutterYPt: Float = 0f,
    val placements: List<PagePlacement> = emptyList(),
    val bleedPt: Float = 0f,
    val showCropMarks: Boolean = false,
    val showRegistrationTargets: Boolean = false,
    val showSafeZone: Boolean = false
)

/**
 * Comprehensive configuration settings for all imposition operations.
 */
data class ImpositionConfig(
    val mode: ImpositionToolMode = ImpositionToolMode.N_UP,
    val targetPaperSize: PaperSize = PaperSize(PaperPreset.A4),
    val isLandscape: Boolean = false,
    val fitMode: FitMode = FitMode.FIT,

    // N-Up & Grid settings
    val gridRows: Int = 2,
    val gridCols: Int = 2,
    val marginTopMm: Float = 10f,
    val marginBottomMm: Float = 10f,
    val marginLeftMm: Float = 10f,
    val marginRightMm: Float = 10f,
    val gutterXMm: Float = 5f,
    val gutterYMm: Float = 5f,

    // Booklet settings
    val bindingDirection: BindingDirection = BindingDirection.LEFT_WESTERN,
    val signatureSize: Int = 0, // 0 = single signature (all pages in 1 booklet)
    val autoBlankPages: Boolean = true,

    // Card & Flashcard settings
    val cardMode: CardMode = CardMode.SEQUENTIAL,
    val cardRepeatCount: Int = 1,

    // Crop & Resize settings
    val cropBox: NormalizedCropBox = NormalizedCropBox(),

    // Bleeds & Marks settings
    val bleedMm: Float = 3f,
    val bleedMethod: BleedMethod = BleedMethod.WHITE_BORDER,
    val showCropMarks: Boolean = true,
    val showRegistrationTargets: Boolean = false,
    val showSafeZones: Boolean = false,

    // Zine settings
    val zineType: ZineType = ZineType.ONE_SHEET_8PAGE
)
