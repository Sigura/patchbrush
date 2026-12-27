package com.patchbrush.editor

import core.brush.TipShape
import org.jetbrains.compose.resources.StringResource
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class Tool(val label: StringResource, val hasBrushSize: Boolean = false) {
    PAN(Res.string.tool_pan),
    BRUSH(Res.string.tool_brush, hasBrushSize = true),
    LINE(Res.string.tool_line, hasBrushSize = true),
    ERASER(Res.string.tool_eraser, hasBrushSize = true),
    WET(Res.string.tool_wet, hasBrushSize = true),
    CLONE(Res.string.tool_clone, hasBrushSize = true),
    HEAL(Res.string.tool_heal, hasBrushSize = true),
    EYEDROPPER(Res.string.tool_eyedropper),
    CROP(Res.string.tool_crop),
    MOVE(Res.string.tool_move),
    RECTANGLE(Res.string.tool_rectangle),
    LASSO(Res.string.tool_lasso),
    WAND(Res.string.tool_wand);

    val selects: Boolean get() = this == RECTANGLE || this == LASSO || this == WAND

    /** Draws strokes; Heal only marks what to fill. */
    val paints: Boolean get() = hasBrushSize && this != HEAL
    val usesColor: Boolean get() = this == BRUSH || this == LINE || this == WET || this == EYEDROPPER

    /** A single tap already does something, so two of them must not zoom. */
    val actsOnTap: Boolean get() = hasBrushSize || this == WAND || this == EYEDROPPER

    /** Paints with the chosen colour, so a phone has it picked from the image first. */
    val picksColorFirst: Boolean get() = this == BRUSH || this == LINE || this == WET
}

/** A button of the tool rail. Select stands for Rectangle, Lasso and Wand, and shows the one used last. */
enum class RailItem(val tool: Tool?) {
    HEAL(Tool.HEAL), BRUSH(Tool.BRUSH), LINE(Tool.LINE), ERASER(Tool.ERASER), WET(Tool.WET), CLONE(Tool.CLONE),
    EYEDROPPER(Tool.EYEDROPPER), SELECT(null), CROP(Tool.CROP), MOVE(Tool.MOVE), PAN(Tool.PAN),
}

enum class SizeMode(val label: StringResource) { SCREEN(Res.string.size_screen), IMAGE(Res.string.size_image) }

/** How far around the hole Smart Patch looks for material, as a share of the hole's longer side. */
/** What fills the holes of Heal and of a filled selection. */
enum class FillEngine(val label: StringResource) {
    /** Smart Patch: texture copied from around the hole. */
    TEXTURE(Res.string.engine_texture),
    NEURAL(Res.string.engine_neural),
}

enum class SearchArea(val label: StringResource, val marginFactor: Double) {
    NEAR(Res.string.search_near, 0.5),
    NORMAL(Res.string.search_normal, 0.75),
    WIDE(Res.string.search_wide, 1.5),
}

/** `ratio` is width / height; null for free and for the image's own ratio. */
enum class CropRatio(val label: String?, val ratio: Double?) {
    FREE(null, null),
    ORIGINAL(null, null),
    R1_1("1:1", 1.0),
    R4_3("4:3", 4 / 3.0),
    R3_4("3:4", 3 / 4.0),
    R3_2("3:2", 3 / 2.0),
    R2_3("2:3", 2 / 3.0),
    R16_9("16:9", 16 / 9.0),
    R9_16("9:16", 9 / 16.0);

    /** Null when the frame is free. */
    fun of(width: Int, height: Int): Double? = if (this == ORIGINAL) width.toDouble() / height else ratio
}

/** Options of all tools; shares run from 0 to 1. */
data class ToolSettings(
    /** Diameter in dp, used in [SizeMode.SCREEN]. */
    val sizeScreen: Float = 24f,
    /** Diameter in image pixels, used in [SizeMode.IMAGE]. */
    val sizeImage: Float = 60f,
    val sizeMode: SizeMode = SizeMode.SCREEN,
    val hardness: Float = 0.8f,
    val tipShape: TipShape = TipShape.ROUND,
    val opacity: Float = 1f,
    val flow: Float = 1f,
    /** Distance between dabs as a share of the diameter. */
    val spacing: Float = 0.15f,
    val pressureSize: Boolean = true,
    val pressureFlow: Boolean = false,
    /** Pressure sets the width of the Heal mask. */
    val pressureMask: Boolean = false,
    /** Fingers move the image instead of using the tool, once a pen was seen. */
    val penOnly: Boolean = false,
    val wetness: Float = 0.5f,
    val mix: Float = 0.5f,
    val cloneMerged: Boolean = false,
    /** The clone stamp paints a straight line from where it is pressed to where it is released. */
    val cloneLine: Boolean = false,
    val color: Int = 0xFF000000.toInt(),
    /** Newest first. */
    val recentColors: List<Int> = emptyList(),
    val sampleSize: Int = 1,
    val tolerance: Int = 32,
    val cropRatio: CropRatio = CropRatio.FREE,
    val cropSnap: Int = 1,
    val searchArea: SearchArea = SearchArea.NORMAL,
    /** Neural only where the app has a model. */
    val fillEngine: FillEngine = FillEngine.TEXTURE,
    /** Smart Patch compares squares of 2 × this + 1 pixels. */
    val patchRadius: Int = 3,
    /** How much of the rebuilt pixels one Heal mixes in; a few heals in a row reach a full fill. */
    val healStrength: Float = 0.4f,
    /** Fill on release; otherwise strokes collect until the user applies them. */
    val autoApply: Boolean = true,
    val showMask: Boolean = true,
    /** Quality of JPEG and WebP files, up to 100. */
    val quality: Int = 95,
    /** The user knows that edited Ultra HDR photos are saved in standard range. */
    val hdrNoticeSeen: Boolean = false,
    /** The user has seen the hint about touch gestures. */
    val gestureHintSeen: Boolean = false,
    /** The tool options show the settings that are seldom changed. */
    val moreOptions: Boolean = false,
    /** Choosing Brush, Line or Wet, even again, starts by picking a colour from the image. */
    val pickOnSelect: Boolean = true,
    val railOrder: List<RailItem> = RailItem.entries,
    val railHidden: Set<RailItem> = emptySet(),
) {
    val size: Float get() = if (sizeMode == SizeMode.SCREEN) sizeScreen else sizeImage

    /** In the image, up to a tenth of its shorter side, and at least [SMALLEST_TOP] px. */
    fun sizes(shorterSide: Int?): ClosedFloatingPointRange<Float> =
        if (sizeMode == SizeMode.SCREEN) SCREEN_SIZES else 1f..max(SMALLEST_TOP, (shorterSide ?: 0) / 10).toFloat()

    /** [size] as far as an image with `shorterSide` allows it. */
    fun sizeIn(shorterSide: Int?) = size.coerceIn(sizes(shorterSide))

    fun withColor(color: Int) = copy(color = color, recentColors = (listOf(color) + (recentColors - color)).take(RECENT_COLORS))

    /** Swaps `item` with its neighbour `by` places away; at an end nothing moves. */
    fun withRailItemMoved(item: RailItem, by: Int): ToolSettings {
        val from = railOrder.indexOf(item)
        val to = from + by
        if (to !in railOrder.indices) return this
        return copy(railOrder = railOrder.toMutableList().apply { this[from] = this[to]; this[to] = item })
    }

    fun withRailItemShown(item: RailItem, shown: Boolean) = copy(railHidden = if (shown) railHidden - item else railHidden + item)

    fun withSize(size: Float) = if (sizeMode == SizeMode.SCREEN) copy(sizeScreen = size) else copy(sizeImage = size)

    /** One notch of the size slider: about 10%, and at least one whole unit. */
    fun resized(larger: Boolean, shorterSide: Int?): ToolSettings {
        val size = sizeIn(shorterSide)
        val next = if (larger) max((size * STEP).roundToInt(), floor(size).toInt() + 1) else min((size / STEP).roundToInt(), ceil(size).toInt() - 1)
        return withSize(next.toFloat().coerceIn(sizes(shorterSide)))
    }

    /** Brush diameter in image pixels at a zoom of `scale` on a screen with `density` pixels per dp. */
    fun diameterInImage(scale: Double, density: Float, shorterSide: Int?): Double =
        if (sizeMode == SizeMode.SCREEN) sizeScreen * density / scale else sizeIn(shorterSide).toDouble()
}

private const val RECENT_COLORS = 8

val SCREEN_SIZES = 1f..200f

private const val SMALLEST_TOP = 50

private const val STEP = 1.1f

/** Where a size sits on the size slider: equal distances multiply it, so small sizes get as much room as large ones. */
fun sizeToSlider(size: Float) = ln(size)

fun sliderToSize(position: Float) = exp(position).roundToInt().toFloat()

fun sizeSliderRange(sizes: ClosedFloatingPointRange<Float>) = ln(sizes.start)..ln(sizes.endInclusive)

val PATCH_RADII = 2f..8f

val QUALITIES = 10f..100f
