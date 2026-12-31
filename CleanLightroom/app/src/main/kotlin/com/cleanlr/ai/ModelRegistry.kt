package com.cleanlr.ai

import java.io.File

/**
 * AI Feature Categories for CleanLightroom / Editor-Pro-LR On-Demand Model Suite.
 */
enum class ModelCategory(val label: String) {
    INTERACTIVE_SEGMENTATION("Interactive Segmentation"),
    ALPHA_MATTING("Hair-Level Alpha Matting"),
    SKY_SEGMENTATION("Sky Semantic Segmentation"),
    DEPTH_ESTIMATION("16-bit Monocular Depth"),
    OFFLINE_REMOVE("Offline Remove & Clean-Plate"),
    MOBILE_EXPAND("Offline Mobile AI Expand"),
    DESKTOP_FLUX("Optional Desktop LAN Engine"),
    SEMANTIC_SEARCH("CLIP Semantic Photo Search"),
    PORTRAIT_PARSING("Neural Portrait & Body Parsing"),
    ENHANCE_SR("Super Resolution & AI Denoise"),
    EDGE_DETECTION("Neural Edge & Wire Detection")
}

enum class ModelFormat(val ext: String) {
    ONNX("onnx"),
    GGUF("gguf")
}

/**
 * Reactive lifecycle state per model:
 * Covers idle (not downloaded), downloading %, verifying SHA-256, ready (cached offline / local dev fallback), and error.
 */
enum class ModelStatus {
    IDLE,
    DOWNLOADING,
    PAUSED,
    VERIFYING,
    READY,
    BUNDLED_READY,
    INSTALLED,
    NOT_INSTALLED,
    ERROR,
    FAILED
}

typealias DownloadStatus = ModelStatus

sealed class ModelSource {
    data class BundledAsset(val assetPath: String, val sizeBytes: Long) : ModelSource()
    data class LocalFile(val file: File) : ModelSource()
    data object Missing : ModelSource()
}

data class ModelSpec(
    val id: String,
    val displayName: String,
    val category: ModelCategory,
    val format: ModelFormat,
    val quantization: String,
    val approxSizeMb: Int,
    val fileName: String,
    val downloadUrl: String,
    val expectedSha256: String? = null,
    val runsOnMobile: Boolean = true,
    val bundledInApk: Boolean = false,
    val description: String
) {
    /** Backward-compatible alias for earlier UI call sites. */
    val huggingFaceUrl: String get() = downloadUrl
}

typealias AiModelSpec = ModelSpec

data class ModelRuntimeState(
    val spec: ModelSpec,
    val status: ModelStatus = ModelStatus.IDLE,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val verifiedSha256: String? = null,
    val errorMessage: String? = null,
    val isZeroCopyAsset: Boolean = false
) {
    val isReady: Boolean
        get() = status == ModelStatus.READY ||
            status == ModelStatus.INSTALLED ||
            status == ModelStatus.BUNDLED_READY

    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f

    val progressPercent: Int
        get() = (progress * 100f).toInt().coerceIn(0, 100)
}

sealed class DownloadProgressState {
    data object Idle : DownloadProgressState()
    data class Downloading(
        val modelId: String,
        val displayName: String,
        val progressPercent: Int,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : DownloadProgressState()

    data class Verifying(
        val modelId: String,
        val displayName: String
    ) : DownloadProgressState()

    data class Ready(
        val modelId: String,
        val displayName: String,
        val verifiedSha256: String?
    ) : DownloadProgressState()

    data class Error(
        val modelId: String,
        val displayName: String,
        val message: String
    ) : DownloadProgressState()
}

data class StorageSummary(
    val installedModelsBytes: Long,
    val bundledAssetsBytes: Long,
    val localOverrideBytes: Long,
    val availableDeviceBytes: Long,
    val bundledCount: Int,
    val installedCount: Int,
    val totalRegistryCount: Int
)

/**
 * Central Registry of Lightweight Quantized AI Models.
 *
 * Keeps the base APK ultra-lightweight by moving heavy `.onnx` files out of `assets/`
 * into on-demand storage under `context.filesDir/ai_models/`.
 *
 * Replace each `TODO_MODEL_URL` placeholder with your hosted GitHub Release or Hugging Face
 * direct download `.onnx` URL before shipping online. Local dev storage fallback in
 * `filesDir/ai_models/`, external app storage, or dev `assets/models/` works automatically.
 */
object ModelRegistry {
    const val FILES_AI_MODELS_DIR = "ai_models"
    const val LEGACY_MODELS_DIR = "byom_models"
    const val ASSETS_MODELS_DIR = "models"
    const val MANIFEST_ASSET_PATH = "models/models_manifest.json"
    const val SD_PROMPT_EMBEDS_ASSET_PATH = "models/sd_prompt_embeds.bin"

    const val ID_BIREFNET_LITE = "birefnet_lite_fp16"
    const val ID_MOBILESAM = "mobilesam_int8"
    const val ID_MOBILESAM_DECODER = "mobilesam_decoder_fp16"
    const val ID_SEGFORMER_SKY = "segformer_b0_ade20k_int8"
    const val ID_DEPTH_ANYTHING_V2 = "depth_anything_v2_small_fp16"
    const val ID_LAMA = "lama_fp16"
    const val ID_SD_TURBO_INPAINT = "sd_turbo_inpaint_int8"
    const val ID_SD_VAE_ENCODER = "sd_vae_encoder_int8"
    const val ID_SD_VAE_DECODER = "sd_vae_decoder_int8"
    const val ID_HYPERSD_LCM = ID_SD_TURBO_INPAINT
    const val ID_FLUX2_KLEIN = "flux2_klein_4b_gguf"
    const val ID_MOBILECLIP_IMAGE = "mobileclip_s0_image_int8"
    const val ID_MOBILECLIP_TEXT = "mobileclip_s0_text_int8"
    const val ID_PORTRAIT_PARSE = "face_parsing_bisenet_int8"
    const val ID_SUPER_RES = "realesrgan_x2_int8"
    const val ID_AI_DENOISE = "nafnet_denoise_int8"
    const val ID_TEED_EDGE = "teed_biped_edge"
    const val ID_LDC_EDGE = "ldc_biped_edge"

    // Hosted ONNX Release URLs — defaults to local FastAPI model host on emulator (`http://10.0.2.2:8000/v1/models`).
    // Override via Model Manager custom HTTPS base URL (GitHub Releases / Hugging Face / R2) for production builds.
    const val DEFAULT_MODEL_BASE_URL = "http://10.0.2.2:8000/v1/models"
    const val URL_BIREFNET_LITE = "$DEFAULT_MODEL_BASE_URL/birefnet_lite_fp16.onnx"
    const val URL_MOBILESAM = "$DEFAULT_MODEL_BASE_URL/mobilesam_int8.onnx"
    const val URL_MOBILESAM_DECODER = "$DEFAULT_MODEL_BASE_URL/mobilesam_decoder_fp16.onnx"
    const val URL_SEGFORMER_SKY = "$DEFAULT_MODEL_BASE_URL/segformer_b0_ade20k_int8.onnx"
    const val URL_DEPTH_ANYTHING_V2 = "$DEFAULT_MODEL_BASE_URL/depth_anything_v2_small_fp16.onnx"
    const val URL_LAMA = "$DEFAULT_MODEL_BASE_URL/lama_fp16.onnx"
    const val URL_SD_TURBO_INPAINT = "$DEFAULT_MODEL_BASE_URL/sd_turbo_inpaint_int8.onnx"
    const val URL_SD_VAE_ENCODER = "$DEFAULT_MODEL_BASE_URL/sd_vae_encoder_int8.onnx"
    const val URL_SD_VAE_DECODER = "$DEFAULT_MODEL_BASE_URL/sd_vae_decoder_int8.onnx"
    const val URL_FLUX2_KLEIN = "$DEFAULT_MODEL_BASE_URL/flux2-klein-4b-Q4_K_M.gguf"
    const val URL_MOBILECLIP_IMAGE = "$DEFAULT_MODEL_BASE_URL/mobileclip_s0_image_int8.onnx"
    const val URL_MOBILECLIP_TEXT = "$DEFAULT_MODEL_BASE_URL/mobileclip_s0_text_int8.onnx"
    const val URL_PORTRAIT_PARSE = "$DEFAULT_MODEL_BASE_URL/face_parsing_bisenet_int8.onnx"
    const val URL_SUPER_RES = "$DEFAULT_MODEL_BASE_URL/realesrgan_x2_int8.onnx"
    const val URL_AI_DENOISE = "$DEFAULT_MODEL_BASE_URL/nafnet_denoise_int8.onnx"
    const val URL_TEED_EDGE = "$DEFAULT_MODEL_BASE_URL/teed_biped_fp32.onnx"
    const val URL_LDC_EDGE = "$DEFAULT_MODEL_BASE_URL/ldc_biped_fp32.onnx"
    const val SIDELOAD_DEVICE_DIR = "/sdcard/Download/cleanlr_ai_models"
    const val SIDELOAD_ADB_COMMAND = "adb push hosted_ai_models/. /sdcard/Download/cleanlr_ai_models/"
    const val MISSING_SEGFORMER_NOTE = "segformer_b0_ade20k_int8.onnx is bundled in APK assets/models/ (4.2 MB INT8)."

    fun isPlaceholderUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.isEmpty() ||
            trimmed.startsWith("TODO_MODEL_URL", ignoreCase = true) ||
            (!trimmed.startsWith("https://", ignoreCase = true) && !trimmed.startsWith("http://", ignoreCase = true))
    }

    /**
     * Combines a user-configured HTTPS release base URL with [fileName], or returns empty string if invalid.
     */
    fun resolveUrlFromBase(baseUrl: String?, fileName: String): String {
        val cleanBase = baseUrl?.trim()?.trimEnd('/').orEmpty()
        if (cleanBase.isEmpty() || isPlaceholderUrl(cleanBase)) return ""
        return "$cleanBase/$fileName"
    }

    val ALL_MODELS: List<ModelSpec> = listOf(
        ModelSpec(
            id = ID_BIREFNET_LITE,
            displayName = "BiRefNet-Lite Alpha Matting",
            category = ModelCategory.ALPHA_MATTING,
            format = ModelFormat.ONNX,
            quantization = "FP16",
            approxSizeMb = 109,
            fileName = "birefnet_lite_fp16.onnx",
            downloadUrl = URL_BIREFNET_LITE,
            expectedSha256 = "d39b897ceb16ae654c1731f3dba0cf9b368d9cae74b5a57459b455cc8bfec402",
            runsOnMobile = true,
            bundledInApk = true,
            description = "Fixed built-in FP16 continuous 0.0–1.0 hair-strand alpha matte with fine edge preservation for Select Subject & Optical Blur."
        ),
        ModelSpec(
            id = ID_MOBILESAM,
            displayName = "MobileSAM / SAM 2.1 Tiny",
            category = ModelCategory.INTERACTIVE_SEGMENTATION,
            format = ModelFormat.ONNX,
            quantization = "INT8",
            approxSizeMb = 50,
            fileName = "mobilesam_int8.onnx",
            downloadUrl = URL_MOBILESAM,
            expectedSha256 = "bb93629d897c07493b3df46b1e40b2a27c9211f0ae623c748c6e801910bd730c",
            runsOnMobile = true,
            bundledInApk = true,
            description = "Fixed built-in INT8 tap/box & offline subject segmentation (SAM 2.1 Tiny Encoder)."
        ),
        ModelSpec(
            id = ID_MOBILESAM_DECODER,
            displayName = "SAM 2.1 Tiny Mask Decoder",
            category = ModelCategory.INTERACTIVE_SEGMENTATION,
            format = ModelFormat.ONNX,
            quantization = "FP16",
            approxSizeMb = 11,
            fileName = "mobilesam_decoder_fp16.onnx",
            downloadUrl = URL_MOBILESAM_DECODER,
            expectedSha256 = null,
            runsOnMobile = true,
            bundledInApk = true,
            description = "Fixed built-in FP16 prompt encoder & mask decoder (~11 MB) paired with SAM 2.1 Tiny for hairline Select Objects."
        ),
        ModelSpec(
            id = ID_SEGFORMER_SKY,
            displayName = "SegFormer-B0 ADE20K Sky",
            category = ModelCategory.SKY_SEGMENTATION,
            format = ModelFormat.ONNX,
            quantization = "INT8",
            approxSizeMb = 4,
            fileName = "segformer_b0_ade20k_int8.onnx",
            downloadUrl = URL_SEGFORMER_SKY,
            expectedSha256 = "9a98d6daf3d926869ab8cc4c2ed7374a2bc23b889bb7ca3b0915d15e3c4756bb",
            runsOnMobile = true,
            bundledInApk = true,
            description = "Fixed built-in INT8 ADE20K sky semantic logit extractor (4.2 MB) refined through GPU GLSL Fast Guided Filter."
        ),
        ModelSpec(
            id = ID_DEPTH_ANYTHING_V2,
            displayName = "Depth Anything V2 Small",
            category = ModelCategory.DEPTH_ESTIMATION,
            format = ModelFormat.ONNX,
            quantization = "FP16",
            approxSizeMb = 48,
            fileName = "depth_anything_v2_small_fp16.onnx",
            downloadUrl = URL_DEPTH_ANYTHING_V2,
            expectedSha256 = "2df6223f206b5164e21f664ace61dabeb9bb6a49b8b5a3e00510b4807d0f5b04",
            runsOnMobile = true,
            bundledInApk = true,
            description = "Fixed built-in FP16 0.0–1.0 monocular depth map powering Lens Blur & Depth Range."
        ),
        ModelSpec(
            id = ID_LAMA,
            displayName = "LaMa Inpainting (Fast Mode)",
            category = ModelCategory.OFFLINE_REMOVE,
            format = ModelFormat.ONNX,
            quantization = "FP16",
            approxSizeMb = 99,
            fileName = "lama_fp16.onnx",
            downloadUrl = URL_LAMA,
            expectedSha256 = "b2b1d6971fa703b925e56f41e7c46022fbe67b34f7d4acfae3dff03c23d6f820",
            runsOnMobile = true,
            bundledInApk = true,
            description = "Fixed built-in FP16 lightweight Remove / Inpainting & Clean-Plate engine."
        ),
        ModelSpec(
            id = ID_SD_TURBO_INPAINT,
            displayName = "SD-Turbo Inpaint UNet",
            category = ModelCategory.MOBILE_EXPAND,
            format = ModelFormat.ONNX,
            quantization = "INT8",
            approxSizeMb = 350,
            fileName = "sd_turbo_inpaint_int8.onnx",
            downloadUrl = URL_SD_TURBO_INPAINT,
            expectedSha256 = "933b206211c370be04aa15084a072a3b51d0635ef0a47c924929f06b5779a1ca",
            runsOnMobile = true,
            bundledInApk = false,
            description = "Generative AI Expand UNet for complex scene synthesis with multi-band seam blending."
        ),
        ModelSpec(
            id = ID_SD_VAE_ENCODER,
            displayName = "SD-Turbo VAE Encoder",
            category = ModelCategory.MOBILE_EXPAND,
            format = ModelFormat.ONNX,
            quantization = "INT8",
            approxSizeMb = 36,
            fileName = "sd_vae_encoder_int8.onnx",
            downloadUrl = URL_SD_VAE_ENCODER,
            expectedSha256 = "dbbfe2d5c4e3d15262f65b9357aaf1436ecee5c36f40467700d10d862d9b128e",
            runsOnMobile = true,
            bundledInApk = false,
            description = "Encodes 512×512 canvas tiles into 4×64×64 latents for Generative AI Expand."
        ),
        ModelSpec(
            id = ID_SD_VAE_DECODER,
            displayName = "SD-Turbo VAE Decoder",
            category = ModelCategory.MOBILE_EXPAND,
            format = ModelFormat.ONNX,
            quantization = "INT8",
            approxSizeMb = 50,
            fileName = "sd_vae_decoder_int8.onnx",
            downloadUrl = URL_SD_VAE_DECODER,
            expectedSha256 = "eb90fd020a5d6a160c3fc7c0f877cdd74d4f3a78d080ca82861397ff536651c2",
            runsOnMobile = true,
            bundledInApk = false,
            description = "Decodes denoised 4×64×64 latents into 512×512 RGB outpainted patches."
        ),
        ModelSpec(
            id = ID_FLUX2_KLEIN,
            displayName = "FLUX.2 Klein 4B (Desktop LAN)",
            category = ModelCategory.DESKTOP_FLUX,
            format = ModelFormat.GGUF,
            quantization = "Q4_K_M",
            approxSizeMb = 2800,
            fileName = "flux2-klein-4b-Q4_K_M.gguf",
            downloadUrl = URL_FLUX2_KLEIN,
            expectedSha256 = null,
            runsOnMobile = false,
            bundledInApk = false,
            description = "Optional Desktop/LAN Wi-Fi bridge engine for ultra-high-res outpainting."
        ),
        ModelSpec(
            id = ID_MOBILECLIP_IMAGE,
            displayName = "MobileCLIP-S0 Image Encoder",
            category = ModelCategory.SEMANTIC_SEARCH,
            format = ModelFormat.ONNX,
            quantization = "INT8",
            approxSizeMb = 12,
            fileName = "mobileclip_s0_image_int8.onnx",
            downloadUrl = URL_MOBILECLIP_IMAGE,
            expectedSha256 = null,
            runsOnMobile = true,
            bundledInApk = false,
            description = "Computes 512-dim offline semantic image vectors in SQLite for natural-language photo search."
        ),
        ModelSpec(
            id = ID_MOBILECLIP_TEXT,
            displayName = "MobileCLIP-S0 Text Encoder",
            category = ModelCategory.SEMANTIC_SEARCH,
            format = ModelFormat.ONNX,
            quantization = "INT8",
            approxSizeMb = 24,
            fileName = "mobileclip_s0_text_int8.onnx",
            downloadUrl = URL_MOBILECLIP_TEXT,
            expectedSha256 = null,
            runsOnMobile = true,
            bundledInApk = false,
            description = "Encodes natural-language queries offline for instant CLIP cosine matching."
        ),
        ModelSpec(
            id = ID_PORTRAIT_PARSE,
            displayName = "BiSeNet 19-Class Portrait Parser",
            category = ModelCategory.PORTRAIT_PARSING,
            format = ModelFormat.ONNX,
            quantization = "INT8",
            approxSizeMb = 14,
            fileName = "face_parsing_bisenet_int8.onnx",
            downloadUrl = URL_PORTRAIT_PARSE,
            expectedSha256 = null,
            runsOnMobile = true,
            bundledInApk = false,
            description = "Neural facial skin, hair, eyes, eyebrows, lips, teeth & clothes parser for Select People."
        ),
        ModelSpec(
            id = ID_SUPER_RES,
            displayName = "RealESRGAN 2x Super Resolution",
            category = ModelCategory.ENHANCE_SR,
            format = ModelFormat.ONNX,
            quantization = "INT8",
            approxSizeMb = 17,
            fileName = "realesrgan_x2_int8.onnx",
            downloadUrl = URL_SUPER_RES,
            expectedSha256 = null,
            runsOnMobile = true,
            bundledInApk = false,
            description = "Tiled 2x/4x detail & sharpness AI Super Resolution on Enhance/Export."
        ),
        ModelSpec(
            id = ID_AI_DENOISE,
            displayName = "NAFNet AI RAW/RGB Denoise",
            category = ModelCategory.ENHANCE_SR,
            format = ModelFormat.ONNX,
            quantization = "INT8",
            approxSizeMb = 18,
            fileName = "nafnet_denoise_int8.onnx",
            downloadUrl = URL_AI_DENOISE,
            expectedSha256 = null,
            runsOnMobile = true,
            bundledInApk = false,
            description = "Neural luminance + chroma noise remover preserving fine natural textures."
        ),
        ModelSpec(
            id = ID_TEED_EDGE,
            displayName = "TEED Edge Detector (Fast)",
            category = ModelCategory.EDGE_DETECTION,
            format = ModelFormat.ONNX,
            quantization = "FP32",
            approxSizeMb = 1,
            fileName = "teed_biped_fp32.onnx",
            downloadUrl = URL_TEED_EDGE,
            expectedSha256 = "6137df02dda8fb209b7f3429cba4074aaf393218350e174185f3a06353c63e90",
            runsOnMobile = true,
            bundledInApk = true,
            description = "Ultra-light 58K-param BIPED edge CNN (250 KB) for crisp mask boundaries and focus guides."
        ),
        ModelSpec(
            id = ID_LDC_EDGE,
            displayName = "LDC-B4 Edge & Wire Detector",
            category = ModelCategory.EDGE_DETECTION,
            format = ModelFormat.ONNX,
            quantization = "FP32",
            approxSizeMb = 3,
            fileName = "ldc_biped_fp32.onnx",
            downloadUrl = URL_LDC_EDGE,
            expectedSha256 = "02503cdea80a6da3aecd0cfecdc327fe2fd99207bff63e9bcd843ffb2eb16b63",
            runsOnMobile = true,
            bundledInApk = true,
            description = "High-detail 0.7M-param dense CNN (2.6 MB) for thin powerline detection and precision edge-stop masking."
        )
    )

    val MOBILE_MODELS: List<ModelSpec> = ALL_MODELS.filter { it.runsOnMobile }
    val BUNDLED_MOBILE_MODELS: List<ModelSpec> = ALL_MODELS.filter { it.bundledInApk }
    val EXPAND_DOWNLOAD_IDS: Set<String> = setOf(
        ID_SD_TURBO_INPAINT,
        ID_SD_VAE_ENCODER,
        ID_SD_VAE_DECODER
    )
    val FIXED_BUNDLED_IDS: Set<String> = setOf(
        ID_BIREFNET_LITE,
        ID_MOBILESAM,
        ID_MOBILESAM_DECODER,
        ID_SEGFORMER_SKY,
        ID_DEPTH_ANYTHING_V2,
        ID_LAMA,
        ID_TEED_EDGE,
        ID_LDC_EDGE
    )

    fun byId(id: String): ModelSpec? = ALL_MODELS.find { it.id == id }
}
