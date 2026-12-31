package com.cleanlr.model

import androidx.compose.runtime.Immutable

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonPrimitive

/**
 * CleanLightroom EditRecipe Data Model
 * Compliant with Adobe Camera Raw Process Version 2012 (PV2012) and Document 5 specifications.
 */
@Serializable
enum class GridOverlayType(val displayName: String) {
    RULE_OF_THIRDS("Rule of Thirds"),
    GOLDEN_RATIO("Golden Ratio"),
    DIAGONAL("Diagonal"),
    TRIANGLE("Triangle"),
    GOLDEN_SPIRAL("Golden Spiral"),
    GRID_3X3("3\u00D73")
}

@Serializable
enum class InfoOverlayMode(val displayName: String) {
    NONE("None"),
    INFO_1("Info 1 (File & Size)"),
    INFO_2("Info 2 (Camera EXIF)")
}

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable
@Immutable
data class EditRecipe(
    val version: Int = 1,
    val assetId: String = "sample_image",
    val updatedAt: Long = System.currentTimeMillis(),
    val isHdrEnabled: Boolean = false,
    val hdrLimitEv: Float = 1.0f,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val visualizeHdr: Boolean = false,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val previewSdrDisplay: Boolean = false,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val sdrHighlights: Float = 0f,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val sdrContrast: Float = 0f,
    val basic: BasicAdjustments = BasicAdjustments(),
    val effects: EffectsAdjustments = EffectsAdjustments(),
    val detail: DetailAdjustments = DetailAdjustments(),
    val curves: ToneCurves = ToneCurves.default(),
    val hsl: HslAdjustments = HslAdjustments.default(),
    val colorGrading: ColorGrading = ColorGrading.default(),
    val masks: List<MaskLayer> = emptyList(),
    val crop: CropAdjustments = CropAdjustments(),
    val blur: BlurAdjustments = BlurAdjustments(),
    val optics: OpticsAdjustments = OpticsAdjustments(),
    val profile: String = "Adobe Color",
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val profileAmount: Float = 100.0f,
    // Backward compatibility for legacy stage access
    val presence: PresenceAdjustments = PresenceAdjustments(
        texture = effects.texture,
        clarity = effects.clarity,
        dehaze = effects.dehaze,
        vibrance = basic.vibrance,
        saturation = basic.saturation
    ),
    val isBlackAndWhite: Boolean = false,
    val grayMixer: HslAdjustments = HslAdjustments.default(),
    val pointColor: PointColorAdjustments = PointColorAdjustments()
) {
    /**
     * Tip 465: Complete Unified EditRecipe Sync Helper
     * Keeps duplicate fields in basic, effects, presence, and detail 100% synchronized
     * across Presets, Auto Tone, XMP Import, and the 9-Stage GPU pipeline.
     */
    fun syncLegacyFields(): EditRecipe {
        val syncedVibrance = basic.vibrance
        val syncedSaturation = basic.saturation

        val syncedTexture = effects.texture
        val syncedClarity = effects.clarity
        val syncedDehaze = effects.dehaze

        val syncedVignetteAmount = effects.vignetteAmount
        val syncedVignetteMidpoint = effects.vignetteMidpoint
        val syncedVignetteFeather = effects.vignetteFeather
        val syncedVignetteRoundness = effects.vignetteRoundness
        val syncedVignetteHighlights = effects.vignetteHighlights
        val syncedVignetteStyle = effects.vignetteStyle

        val syncedGrainAmount = effects.grainAmount
        val syncedGrainSize = effects.grainSize
        val syncedGrainRoughness = effects.grainRoughness

        val syncedMoire = detail.moire
        val syncedDefringe = detail.defringe

        val newBasic = basic.copy(vibrance = syncedVibrance, saturation = syncedSaturation)
        val newPresence = PresenceAdjustments(
            texture = syncedTexture,
            clarity = syncedClarity,
            dehaze = syncedDehaze,
            vibrance = syncedVibrance,
            saturation = syncedSaturation
        )
        val newEffects = effects.copy(
            texture = syncedTexture,
            clarity = syncedClarity,
            dehaze = syncedDehaze,
            vignetteAmount = syncedVignetteAmount,
            vignetteMidpoint = syncedVignetteMidpoint,
            vignetteFeather = syncedVignetteFeather,
            vignetteRoundness = syncedVignetteRoundness,
            vignetteHighlights = syncedVignetteHighlights,
            grainAmount = syncedGrainAmount,
            grainSize = syncedGrainSize,
            grainRoughness = syncedGrainRoughness,
            vignetteStyle = syncedVignetteStyle
        )
        val newDetail = detail.copy(
            vignetteAmount = syncedVignetteAmount,
            vignetteMidpoint = syncedVignetteMidpoint,
            vignetteFeather = syncedVignetteFeather,
            vignetteRoundness = syncedVignetteRoundness,
            vignetteHighlights = syncedVignetteHighlights,
            grainAmount = syncedGrainAmount,
            grainSize = syncedGrainSize,
            grainRoughness = syncedGrainRoughness,
            moire = syncedMoire,
            defringe = syncedDefringe,
            vignetteStyle = syncedVignetteStyle
        )
        return copy(
            basic = newBasic,
            presence = newPresence,
            effects = newEffects,
            detail = newDetail
        )
    }
}

/**
 * Guided Upright Reference Line (normalized 0..1 coordinates on the image)
 */
@Serializable
@Immutable
data class GuidedLine(
    val id: String = "",
    val x1: Float = 0.25f,
    val y1: Float = 0.2f,
    val x2: Float = 0.25f,
    val y2: Float = 0.8f
)

/**
 * Tips 401–420: Non-Destructive Crop, Expand & Geometry Adjustments
 */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable
@Immutable
data class CropAdjustments(
    val left: Float = 0.0f,
    val top: Float = 0.0f,
    val right: Float = 1.0f,
    val bottom: Float = 1.0f,
    val rotationDegrees: Float = 0.0f,      // 0, 90, 180, 270 degrees
    val straightenAngle: Float = 0.0f,      // -45.0f to +45.0f degrees
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val aspectRatio: String = "Free",       // "Free", "Original", "1:1", "4:5", "16:9", "9:16", "3:2", "4:3", etc.
    val aspectLocked: Boolean = false,
    val verticalPerspective: Float = 0.0f,  // -100f to +100f (Tip 413)
    val horizontalPerspective: Float = 0.0f, // -100f to +100f (Tip 413)
    val isExpandEnabled: Boolean = false,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val expandAiMode: String = "FAST_LAMA",
    val constrainCrop: Boolean = false,
    val uprightMode: String = "Off",        // "Off", "Auto", "Level", "Vertical", "Full", "Guided"
    val distortion: Float = 0.0f,           // -100f to +100f (barrel / pincushion)
    val geometryRotate: Float = 0.0f,       // -45f to +45f
    val geometryAspect: Float = 0.0f,       // -100f to +100f
    val geometryScale: Float = 100.0f,      // 50f to 200f
    val geometryXOffset: Float = 0.0f,      // -100f to +100f
    val geometryYOffset: Float = 0.0f,      // -100f to +100f
    val guidedLines: List<GuidedLine> = emptyList()
)

@Serializable
@Immutable
data class DepthRefinementStroke(
    val normX: Float,
    val normY: Float,
    val radius: Float = 24f,
    val feather: Float = 50f,
    val flow: Float = 80f,
    val targetDepth: Float = 0.25f,
    val autoMask: Boolean = false
)

@Serializable
@Immutable
data class BlurAdjustments(
    val amount: Float = 0.0f,               // 0f to 100f
    val bokehShape: String = "Circle",      // Circle, Bubble, 5-blade, Ring, Cat eye
    val boost: Float = 0.0f,
    val focalRangeStart: Float = 0.0f,
    val focalRangeEnd: Float = 1.0f,
    val focusMode: String = "Subject",      // "Subject" or "Point"
    val pointFocusX: Float = 0.5f,
    val pointFocusY: Float = 0.5f,
    val depthRefinements: List<DepthRefinementStroke> = emptyList()
)

@Serializable
@Immutable
data class OpticsAdjustments(
    val removeChromaticAberration: Boolean = false,
    val enableLensCorrections: Boolean = false,
    val distortion: Float = 0.0f,
    val vignetteAmount: Float = 0.0f,
    val defringePurpleAmount: Float = 0.0f,
    val defringeGreenAmount: Float = 0.0f,
    val purpleHueMin: Float = 20.0f,
    val purpleHueMax: Float = 70.0f,
    val greenHueMin: Float = 20.0f,
    val greenHueMax: Float = 70.0f,
    val lensMake: String = "Auto",
    val lensModel: String = "Default Lens Profile"
)

@Serializable
@Immutable
data class BasicAdjustments(
    val exposure: Float = 0.0f,         // -5.0f to +5.0f EV
    val contrast: Float = 0.0f,         // -100f to +100f
    val highlights: Float = 0.0f,       // -100f to +100f
    val shadows: Float = 0.0f,          // -100f to +100f
    val whites: Float = 0.0f,           // -100f to +100f
    val blacks: Float = 0.0f,           // -100f to +100f
    val temperature: Float = 5500.0f,   // 2000f to 50000f Kelvin
    val tint: Float = 0.0f,             // -150f to +150f
    val vibrance: Float = 0.0f,         // -100f to +100f (Document 5)
    val saturation: Float = 0.0f        // -100f to +100f (Document 5)
)

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable
@Immutable
data class EffectsAdjustments(
    val texture: Float = 0.0f,          // -100f to +100f
    val clarity: Float = 0.0f,          // -100f to +100f (Local Laplacian)
    val dehaze: Float = 0.0f,           // -100f to +100f
    val vignetteAmount: Float = 0.0f,   // -100f to +100f
    val vignetteMidpoint: Float = 50.0f,// 0f to 100f (50 default)
    val vignetteFeather: Float = 50.0f, // 0f to 100f (50 default)
    val vignetteRoundness: Float = 0.0f,// -100f to +100f (0 default)
    val vignetteHighlights: Float = 0.0f,// 0f to 100f (0 default)
    val grainAmount: Float = 0.0f,      // 0f to 100f
    val grainSize: Float = 25.0f,       // 0f to 100f (25 default)
    val grainRoughness: Float = 50.0f,  // 0f to 100f (50 default)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val vignetteStyle: String = "Highlight Priority"
)

@Serializable
@Immutable
data class PresenceAdjustments(
    val texture: Float = 0.0f,          // -100f to +100f
    val clarity: Float = 0.0f,          // -100f to +100f
    val dehaze: Float = 0.0f,           // -100f to +100f
    val vibrance: Float = 0.0f,         // -100f to +100f
    val saturation: Float = 0.0f        // -100f to +100f
)

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable
@Immutable
data class DetailAdjustments(
    val sharpening: Float = 0.0f,       // 0f to 150f (neutral 0.0f, Raw default 40.0f)
    val sharpenRadius: Float = 1.0f,    // 0.5f to 3.0f (1.0 default)
    val sharpenDetail: Float = 25.0f,   // 0f to 100f (25 default)
    val sharpenMasking: Float = 0.0f,   // 0f to 100f (0 default)
    val luminanceNoise: Float = 0.0f,   // 0f to 100f (0 default)
    val luminanceDetail: Float = 50.0f, // 0f to 100f (50 default)
    val luminanceContrast: Float = 0.0f,// 0f to 100f (0 default)
    val colorNoise: Float = 25.0f,      // 0f to 100f (25 default)
    val colorDetail: Float = 50.0f,     // 0f to 100f (50 default)
    val colorSmoothness: Float = 50.0f, // 0f to 100f (50 default)
    val vignetteAmount: Float = 0.0f,
    val vignetteMidpoint: Float = 50.0f,
    val vignetteFeather: Float = 50.0f,
    val grainAmount: Float = 0.0f,
    val grainSize: Float = 25.0f,
    val grainRoughness: Float = 50.0f,
    val vignetteRoundness: Float = 0.0f,
    val vignetteHighlights: Float = 0.0f,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val moire: Float = 0.0f,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val defringe: Float = 0.0f,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val vignetteStyle: String = "Highlight Priority"
) {
    // Backward compatibility aliases synced to primary fields
    val masking: Float get() = sharpenMasking
    val noiseReduction: Float get() = luminanceNoise

    fun copy(
        sharpening: Float = this.sharpening,
        masking: Float,
        noiseReduction: Float = this.luminanceNoise
    ): DetailAdjustments = copy(
        sharpening = sharpening,
        sharpenMasking = masking,
        luminanceNoise = noiseReduction
    )
}

@Serializable
@Immutable
data class CurvePoint(val x: Float, val y: Float)

@Serializable
@Immutable
data class ToneCurves(
    val composite: List<CurvePoint> = listOf(CurvePoint(0f, 0f), CurvePoint(255f, 255f)),
    val red: List<CurvePoint> = listOf(CurvePoint(0f, 0f), CurvePoint(255f, 255f)),
    val green: List<CurvePoint> = listOf(CurvePoint(0f, 0f), CurvePoint(255f, 255f)),
    val blue: List<CurvePoint> = listOf(CurvePoint(0f, 0f), CurvePoint(255f, 255f)),
    // Parametric splits & pointCurve alias for pipeline compatibility
    val parametricHighlights: Float = 0.0f,
    val parametricLights: Float = 0.0f,
    val parametricDarks: Float = 0.0f,
    val parametricShadows: Float = 0.0f,
    val splitShadow: Float = 64.0f,
    val splitMid: Float = 128.0f,
    val splitHighlight: Float = 192.0f,
    val pointCurve: List<CurvePoint> = composite
) {
    companion object {
        fun default() = ToneCurves()
    }
}

@Serializable
@Immutable
data class HslValues(
    val hue: Float = 0.0f,        // -100 to +100
    val saturation: Float = 0.0f, // -100 to +100
    val luminance: Float = 0.0f   // -100 to +100
)

typealias HslChannel = HslValues

@Serializable
@Immutable
data class HslAdjustments(
    val red: HslValues = HslValues(),
    val orange: HslValues = HslValues(),
    val yellow: HslValues = HslValues(),
    val green: HslValues = HslValues(),
    val aqua: HslValues = HslValues(),
    val blue: HslValues = HslValues(),
    val purple: HslValues = HslValues(),
    val magenta: HslValues = HslValues()
) {
    companion object {
        fun default() = HslAdjustments()
    }
}

@Serializable
@Immutable
data class ColorGradingWheel(
    val hue: Float = 0.0f,        // 0 to 360 degrees
    val saturation: Float = 0.0f, // 0 to 100
    val luminance: Float = 0.0f   // -100 to +100
)

@Serializable
@Immutable
data class ColorGrading(
    val shadows: ColorGradingWheel = ColorGradingWheel(),
    val midtones: ColorGradingWheel = ColorGradingWheel(),
    val highlights: ColorGradingWheel = ColorGradingWheel(),
    val global: ColorGradingWheel = ColorGradingWheel(),
    val blending: Float = 50.0f,  // 0 to 100 (50 default)
    val balance: Float = 0.0f     // -100 to +100 (0 default)
) {
    companion object {
        fun default() = ColorGrading()
    }
}

@Serializable
@Immutable
data class PointColorSwatch(
    val id: String = "pc_1",
    val sourceHue: Float = 0.0f,        // 0..360
    val sourceSaturation: Float = 0.5f, // 0..1
    val sourceLuminance: Float = 0.5f,  // 0..1
    val hueShift: Float = 0.0f,         // -100..+100
    val saturationShift: Float = 0.0f,  // -100..+100
    val luminanceShift: Float = 0.0f,   // -100..+100
    val range: Float = 50.0f,           // 0..100 overall span
    val isActive: Boolean = false
)

@Serializable
@Immutable
data class PointColorAdjustments(
    val swatches: List<PointColorSwatch> = emptyList(),
    val activeIndex: Int = 0
) {
    companion object {
        fun default() = PointColorAdjustments()
    }
}

// -----------------------------------------------------------------------------
// Phase 5 Masking Architecture & Sealed SubMask Hierarchy
// -----------------------------------------------------------------------------

@Serializable
enum class MaskCombineMode {
    ADD,
    SUBTRACT,
    INTERSECT
}

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable
@Immutable
data class MaskLayer(
    val id: String = "",
    val name: String = "",
    val enabled: Boolean = true,
    val opacity: Float = 1.0f,
    val subMasks: List<SubMask> = emptyList(),
    val localAdjustments: BasicAdjustments = BasicAdjustments(),
    val effectsAdjustments: EffectsAdjustments = EffectsAdjustments(),
    val detailAdjustments: DetailAdjustments = DetailAdjustments(),
    val hslAdjustments: HslAdjustments = HslAdjustments(),
    val pointColorAdjustments: PointColorAdjustments = PointColorAdjustments(),
    val colorGrading: ColorGrading = ColorGrading(),
    val curves: ToneCurves = ToneCurves(),
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val localHue: Float = 0.0f,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val localHueFine: Boolean = false,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val moire: Float = 0.0f,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val defringe: Float = 0.0f
)

@Serializable
@Immutable
sealed class SubMask {
    abstract val id: String
    abstract val isInverted: Boolean
    abstract val combineMode: MaskCombineMode

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @Serializable
    @Immutable
    data class Brush(
        override val id: String,
        override val isInverted: Boolean = false,
        override val combineMode: MaskCombineMode = MaskCombineMode.ADD,
        val points: List<BrushStrokePoint> = emptyList(),
        @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
        val autoMask: Boolean = false
    ) : SubMask()

    @Serializable
    @Immutable
    data class LinearGradient(
        override val id: String,
        override val isInverted: Boolean = false,
        override val combineMode: MaskCombineMode = MaskCombineMode.ADD,
        val startX: Float = 0f,
        val startY: Float = 0f,
        val endX: Float = 0f,
        val endY: Float = 0f
    ) : SubMask()

    @Serializable
    @Immutable
    data class RadialGradient(
        override val id: String,
        override val isInverted: Boolean = false,
        override val combineMode: MaskCombineMode = MaskCombineMode.ADD,
        val centerX: Float = 0.5f,
        val centerY: Float = 0.5f,
        val radiusX: Float = 0.25f,
        val radiusY: Float = 0.25f,
        val rotationDegrees: Float = 0f,
        val feather: Float = 50f
    ) : SubMask()

    @Serializable
    @Immutable
    data class AISubject(
        override val id: String,
        override val isInverted: Boolean = false,
        override val combineMode: MaskCombineMode = MaskCombineMode.ADD,
        val maskAssetPath: String? = null
    ) : SubMask()

    @Serializable
    @Immutable
    data class AISky(
        override val id: String,
        override val isInverted: Boolean = false,
        override val combineMode: MaskCombineMode = MaskCombineMode.ADD,
        val maskAssetPath: String? = null
    ) : SubMask()

    @Serializable
    @Immutable
    data class AIBackground(
        override val id: String,
        override val isInverted: Boolean = false,
        override val combineMode: MaskCombineMode = MaskCombineMode.ADD,
        val maskAssetPath: String? = null
    ) : SubMask()

    @Serializable
    @Immutable
    data class ColorRange(
        override val id: String,
        override val isInverted: Boolean = false,
        override val combineMode: MaskCombineMode = MaskCombineMode.ADD,
        val targetHue: Float = 0f,
        val hueTolerance: Float = 30f,
        val feather: Float = 25f,
        val sampledHues: List<Float> = emptyList(),
        val refine: Float = 50f,
        val sampleRect: List<Float>? = null
    ) : SubMask()

    @Serializable
    @Immutable
    data class LuminanceRange(
        override val id: String,
        override val isInverted: Boolean = false,
        override val combineMode: MaskCombineMode = MaskCombineMode.ADD,
        val minLuminance: Float = 0f,
        val maxLuminance: Float = 100f,
        val feather: Float = 25f,
        val refine: Float = 50f
    ) : SubMask()

    @Serializable
    @Immutable
    data class SelectPeople(
        override val id: String,
        override val isInverted: Boolean = false,
        override val combineMode: MaskCombineMode = MaskCombineMode.ADD,
        val personPart: String = "Entire Person",
        val personIndex: Int? = null
    ) : SubMask()

    @Serializable
    @Immutable
    data class Objects(
        override val id: String,
        override val isInverted: Boolean = false,
        override val combineMode: MaskCombineMode = MaskCombineMode.ADD,
        val tapX: Float = 0.5f,
        val tapY: Float = 0.5f,
        val boxRect: List<Float>? = null
    ) : SubMask()

    @Serializable
    @Immutable
    data class DepthRange(
        override val id: String,
        override val isInverted: Boolean = false,
        override val combineMode: MaskCombineMode = MaskCombineMode.ADD,
        val minDepth: Float = 0.25f,
        val maxDepth: Float = 0.85f,
        val feather: Float = 25f,
        val refine: Float = 50f
    ) : SubMask()
}

/**
 * Brush stroke point with ultra-compact serialization:
 * Serializes as JSON array `[x, y, radius, feather, flow]` instead of verbose object.
 * Guarantees a 500-point brush stroke is < 20KB (approx 12-14KB) to prevent OOM memory bomb.
 */
@Serializable(with = BrushStrokePointSerializer::class)
@Immutable
data class BrushStrokePoint(
    val x: Float,
    val y: Float,
    val radius: Float = 20.0f,
    val feather: Float = 25.0f,
    val flow: Float = 1.0f
)

object BrushStrokePointSerializer : KSerializer<BrushStrokePoint> {
    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("BrushStrokePoint")

    override fun serialize(encoder: Encoder, value: BrushStrokePoint) {
        if (encoder is JsonEncoder) {
            val array = buildJsonArray {
                add(JsonPrimitive(value.x))
                add(JsonPrimitive(value.y))
                add(JsonPrimitive(value.radius))
                add(JsonPrimitive(value.feather))
                add(JsonPrimitive(value.flow))
            }
            encoder.encodeJsonElement(array)
        } else {
            val composite = encoder.beginStructure(descriptor)
            composite.encodeFloatElement(descriptor, 0, value.x)
            composite.encodeFloatElement(descriptor, 1, value.y)
            composite.encodeFloatElement(descriptor, 2, value.radius)
            composite.encodeFloatElement(descriptor, 3, value.feather)
            composite.encodeFloatElement(descriptor, 4, value.flow)
            composite.endStructure(descriptor)
        }
    }

    override fun deserialize(decoder: Decoder): BrushStrokePoint {
        if (decoder is JsonDecoder) {
            val element = decoder.decodeJsonElement()
            return if (element is JsonArray) {
                BrushStrokePoint(
                    x = element[0].jsonPrimitive.float,
                    y = element[1].jsonPrimitive.float,
                    radius = if (element.size > 2) element[2].jsonPrimitive.float else 20.0f,
                    feather = if (element.size > 3) element[3].jsonPrimitive.float else 25.0f,
                    flow = if (element.size > 4) element[4].jsonPrimitive.float else 1.0f
                )
            } else if (element is JsonObject) {
                BrushStrokePoint(
                    x = element["x"]?.jsonPrimitive?.float ?: 0f,
                    y = element["y"]?.jsonPrimitive?.float ?: 0f,
                    radius = element["radius"]?.jsonPrimitive?.float ?: 20.0f,
                    feather = element["feather"]?.jsonPrimitive?.float ?: 25.0f,
                    flow = element["flow"]?.jsonPrimitive?.float ?: 1.0f
                )
            } else {
                BrushStrokePoint(0f, 0f)
            }
        } else {
            return BrushStrokePoint(0f, 0f)
        }
    }
}
