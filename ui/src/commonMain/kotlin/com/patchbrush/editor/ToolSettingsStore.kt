package com.patchbrush.editor

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import core.brush.TipShape
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** `density` converts a brush size stored in pixels by earlier versions. */
class ToolSettingsStore(private val data: DataStore<Preferences>, private val density: Float) : SettingsStore {
    /** Changes whenever any window saves. */
    override val settings: Flow<ToolSettings> = data.data.map(::read)

    override suspend fun load(): ToolSettings = settings.first()

    private fun read(p: Preferences): ToolSettings {
        val d = ToolSettings()
        return ToolSettings(
            sizeScreen = p[SIZE_SCREEN_DP] ?: p[SIZE_SCREEN_PX]?.let { (it / density).coerceIn(SCREEN_SIZES) } ?: d.sizeScreen,
            sizeImage = p[SIZE_IMAGE] ?: d.sizeImage,
            sizeMode = SizeMode.entries.find { it.name == p[SIZE_MODE] } ?: d.sizeMode,
            hardness = p[HARDNESS] ?: d.hardness,
            tipShape = TipShape.entries.find { it.name == p[TIP_SHAPE] } ?: d.tipShape,
            opacity = p[OPACITY] ?: d.opacity,
            flow = p[FLOW] ?: d.flow,
            spacing = p[SPACING] ?: d.spacing,
            pressureSize = p[PRESSURE_SIZE] ?: d.pressureSize,
            pressureFlow = p[PRESSURE_FLOW] ?: d.pressureFlow,
            pressureMask = p[PRESSURE_MASK] ?: d.pressureMask,
            penOnly = p[PEN_ONLY] ?: d.penOnly,
            wetness = p[WETNESS] ?: d.wetness,
            mix = p[MIX] ?: d.mix,
            cloneMerged = p[CLONE_MERGED] ?: d.cloneMerged,
            cloneLine = p[CLONE_LINE] ?: d.cloneLine,
            color = p[COLOR] ?: d.color,
            recentColors = p[RECENT_COLORS]?.split(',')?.mapNotNull { it.toIntOrNull() } ?: d.recentColors,
            sampleSize = p[SAMPLE_SIZE] ?: d.sampleSize,
            tolerance = p[TOLERANCE] ?: d.tolerance,
            cropRatio = CropRatio.entries.find { it.name == p[CROP_RATIO] } ?: d.cropRatio,
            cropSnap = p[CROP_SNAP] ?: d.cropSnap,
            searchArea = SearchArea.entries.find { it.name == p[SEARCH_AREA] } ?: d.searchArea,
            fillEngine = FillEngine.entries.find { it.name == p[FILL_ENGINE] } ?: d.fillEngine,
            patchRadius = p[PATCH_RADIUS] ?: d.patchRadius,
            healStrength = p[HEAL_STRENGTH] ?: d.healStrength,
            autoApply = p[AUTO_APPLY] ?: d.autoApply,
            showMask = p[SHOW_MASK] ?: d.showMask,
            quality = p[QUALITY] ?: d.quality,
            hdrNoticeSeen = p[HDR_NOTICE_SEEN] ?: d.hdrNoticeSeen,
            gestureHintSeen = p[GESTURE_HINT_SEEN] ?: d.gestureHintSeen,
            moreOptions = p[MORE_OPTIONS] ?: d.moreOptions,
            pickOnSelect = p[PICK_ON_SELECT] ?: d.pickOnSelect,
            // Buttons added in a later version join at the end.
            railOrder = p[RAIL_ORDER]?.let { saved -> railItems(saved).let { it + (RailItem.entries - it.toSet()) } } ?: d.railOrder,
            railHidden = p[RAIL_HIDDEN]?.let { railItems(it).toSet() } ?: d.railHidden,
        )
    }

    override suspend fun save(s: ToolSettings) {
        data.edit {
            it[SIZE_SCREEN_DP] = s.sizeScreen
            it[SIZE_IMAGE] = s.sizeImage
            it[SIZE_MODE] = s.sizeMode.name
            it[HARDNESS] = s.hardness
            it[TIP_SHAPE] = s.tipShape.name
            it[OPACITY] = s.opacity
            it[FLOW] = s.flow
            it[SPACING] = s.spacing
            it[PRESSURE_SIZE] = s.pressureSize
            it[PRESSURE_FLOW] = s.pressureFlow
            it[PRESSURE_MASK] = s.pressureMask
            it[PEN_ONLY] = s.penOnly
            it[WETNESS] = s.wetness
            it[MIX] = s.mix
            it[CLONE_MERGED] = s.cloneMerged
            it[CLONE_LINE] = s.cloneLine
            it[COLOR] = s.color
            it[RECENT_COLORS] = s.recentColors.joinToString(",")
            it[SAMPLE_SIZE] = s.sampleSize
            it[TOLERANCE] = s.tolerance
            it[CROP_RATIO] = s.cropRatio.name
            it[CROP_SNAP] = s.cropSnap
            it[SEARCH_AREA] = s.searchArea.name
            it[FILL_ENGINE] = s.fillEngine.name
            it[PATCH_RADIUS] = s.patchRadius
            it[HEAL_STRENGTH] = s.healStrength
            it[AUTO_APPLY] = s.autoApply
            it[SHOW_MASK] = s.showMask
            it[QUALITY] = s.quality
            it[HDR_NOTICE_SEEN] = s.hdrNoticeSeen
            it[GESTURE_HINT_SEEN] = s.gestureHintSeen
            it[MORE_OPTIONS] = s.moreOptions
            it[PICK_ON_SELECT] = s.pickOnSelect
            it[RAIL_ORDER] = s.railOrder.joinToString(",") { item -> item.name }
            it[RAIL_HIDDEN] = s.railHidden.joinToString(",") { item -> item.name }
        }
    }

    private fun railItems(names: String) = names.split(',').mapNotNull { name -> RailItem.entries.find { it.name == name } }

    private companion object {
        val SIZE_SCREEN_PX = floatPreferencesKey("size_screen")
        val SIZE_SCREEN_DP = floatPreferencesKey("size_screen_dp")
        val SIZE_IMAGE = floatPreferencesKey("size_image")
        val SIZE_MODE = stringPreferencesKey("size_mode")
        val HARDNESS = floatPreferencesKey("hardness")
        val TIP_SHAPE = stringPreferencesKey("tip_shape")
        val OPACITY = floatPreferencesKey("opacity")
        val FLOW = floatPreferencesKey("flow")
        val SPACING = floatPreferencesKey("spacing")
        val PRESSURE_SIZE = booleanPreferencesKey("pressure_size")
        val PRESSURE_FLOW = booleanPreferencesKey("pressure_flow")
        val PRESSURE_MASK = booleanPreferencesKey("pressure_mask")
        val PEN_ONLY = booleanPreferencesKey("pen_only")
        val WETNESS = floatPreferencesKey("wetness")
        val MIX = floatPreferencesKey("mix")
        val CLONE_MERGED = booleanPreferencesKey("clone_merged")
        val CLONE_LINE = booleanPreferencesKey("clone_line")
        val COLOR = intPreferencesKey("color")
        val RECENT_COLORS = stringPreferencesKey("recent_colors")
        val SAMPLE_SIZE = intPreferencesKey("sample_size")
        val TOLERANCE = intPreferencesKey("tolerance")
        val CROP_RATIO = stringPreferencesKey("crop_ratio")
        val CROP_SNAP = intPreferencesKey("crop_snap")
        val SEARCH_AREA = stringPreferencesKey("search_area")
        val FILL_ENGINE = stringPreferencesKey("fill_engine")
        val PATCH_RADIUS = intPreferencesKey("patch_radius")
        val HEAL_STRENGTH = floatPreferencesKey("heal_strength")
        val AUTO_APPLY = booleanPreferencesKey("auto_apply")
        val SHOW_MASK = booleanPreferencesKey("show_mask")
        val QUALITY = intPreferencesKey("quality")
        val HDR_NOTICE_SEEN = booleanPreferencesKey("hdr_notice_seen")
        val GESTURE_HINT_SEEN = booleanPreferencesKey("gesture_hint_seen")
        val MORE_OPTIONS = booleanPreferencesKey("more_options")
        val PICK_ON_SELECT = booleanPreferencesKey("pick_on_select")
        val RAIL_ORDER = stringPreferencesKey("rail_order")
        val RAIL_HIDDEN = stringPreferencesKey("rail_hidden")
    }
}
