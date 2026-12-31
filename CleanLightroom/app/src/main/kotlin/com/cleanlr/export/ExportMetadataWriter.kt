package com.cleanlr.export

import androidx.exifinterface.media.ExifInterface
import com.cleanlr.model.EditRecipe
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream

/**
 * Task T5: ExportMetadataWriter
 * 1. Preserves original camera Exif metadata (ISO, ExposureTime, FNumber, FocalLength, Model, GPS).
 * 2. Injects non-destructive EditRecipe into XMP & UserComment so exported photos can be re-imported
 *    with develop settings and history restored.
 * 3. Honors the 7-option Export Metadata Checklist (All, Camera & Camera Raw, Copyright Only,
 *    Title & Caption, Keywords, Person Info, Location Info) across EXIF / IPTC / XMP fields.
 */
object ExportMetadataWriter {

    const val RECIPE_COMMENT_PREFIX = "CLEANLR_RECIPE:"
    const val SOFTWARE_TAG = "StudioRAW 1.0"

    // Standard camera capture Exif tags to preserve from source
    val PRESERVED_TAGS = listOf(
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_FLASH,
        ExifInterface.TAG_LENS_MAKE,
        ExifInterface.TAG_LENS_MODEL,
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF
    )

    private val EXTRA_GPS_TAGS = listOf(
        ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_GPS_PROCESSING_METHOD
    )

    private data class EffectiveMetadataPolicy(
        val cameraRaw: Boolean,
        val copyright: Boolean,
        val titleCaption: Boolean,
        val keywords: Boolean,
        val personInfo: Boolean,
        val locationInfo: Boolean
    )

    private fun resolvePolicy(config: ExportConfig, stripLocationOverride: Boolean = false): EffectiveMetadataPolicy {
        val copyrightOnly = config.metaCopyrightOnly
        val cameraRaw = !copyrightOnly && (config.metaAll || config.metaCameraRaw)
        val copyright = config.metaAll || config.metaCopyrightOnly || config.customCopyright.isNotBlank()
        val titleCaption = !copyrightOnly && (config.metaAll || config.metaTitleCaption)
        val keywords = !copyrightOnly && (config.metaAll || config.metaKeywords)
        val personInfo = !copyrightOnly && (config.metaAll || config.metaPerson)
        val locationInfo = !copyrightOnly &&
            !config.stripLocationInfo &&
            !stripLocationOverride &&
            config.metaLocation &&
            (config.metaAll || config.metaLocation)
        return EffectiveMetadataPolicy(
            cameraRaw = cameraRaw,
            copyright = copyright,
            titleCaption = titleCaption,
            keywords = keywords,
            personInfo = personInfo,
            locationInfo = locationInfo
        )
    }

    /**
     * Injects camera Exif metadata from source and embeds EditRecipe for non-destructive round-trip.
     */
    fun injectMetadata(
        sourceExif: ExifInterface?,
        targetFile: File,
        recipe: EditRecipe
    ) {
        val targetExif = ExifInterface(targetFile.absolutePath)
        copyExifTags(sourceExif, targetExif)
        embedRecipe(targetExif, recipe)
        targetExif.saveAttributes()
    }

    /**
     * Applies full [ExportConfig] metadata policy (EXIF / IPTC / XMP) to [target].
     */
    fun applyConfigMetadata(
        source: ExifInterface?,
        target: ExifInterface,
        recipe: EditRecipe?,
        config: ExportConfig,
        signedC2pa: C2paSignedManifest? = null
    ) {
        copyExifTags(
            source = source,
            target = target,
            stripLocationInfo = config.stripLocationInfo,
            colorSpace = config.colorSpace,
            config = config
        )
        if (recipe != null) {
            embedRecipe(target, recipe, config, signedC2pa)
        } else {
            val xmpPacket = buildMetadataOnlyXmpPacket(config, signedC2pa)
            if (xmpPacket.isNotBlank()) {
                try {
                    target.setAttribute(ExifInterface.TAG_XMP, xmpPacket)
                } catch (e: Exception) {
                    android.util.Log.w("ExportMetadataWriter", "XMP metadata-only write failed: ${e.message}")
                }
            }
        }
    }

    /**
     * Copies preserved Exif metadata tags from source to target.
     * Supports stripping GPS location info, writing EXIF ColorSpace metadata,
     * and honoring the 7-option metadata checklist in [config].
     */
    fun copyExifTags(
        source: ExifInterface?,
        target: ExifInterface,
        stripLocationInfo: Boolean = false,
        colorSpace: ExportColorSpace = ExportColorSpace.SRGB,
        config: ExportConfig? = null
    ) {
        if (config == null) {
            if (source != null) {
                for (tag in PRESERVED_TAGS) {
                    if (stripLocationInfo && tag.startsWith("GPS")) continue
                    val value = source.getAttribute(tag)
                    if (value != null) {
                        target.setAttribute(tag, value)
                    }
                }
            }
            if (stripLocationInfo) {
                for (tag in PRESERVED_TAGS + EXTRA_GPS_TAGS) {
                    if (tag.startsWith("GPS")) target.setAttribute(tag, null)
                }
            }
            target.setAttribute(
                ExifInterface.TAG_COLOR_SPACE,
                if (colorSpace == ExportColorSpace.SRGB) "1" else "65535"
            )
            target.setAttribute(ExifInterface.TAG_SOFTWARE, SOFTWARE_TAG)
            return
        }

        val policy = resolvePolicy(config, stripLocationInfo)

        // 1. Camera & Camera Raw Info
        for (tag in PRESERVED_TAGS) {
            if (tag.startsWith("GPS")) continue
            if (policy.cameraRaw) {
                val value = source?.getAttribute(tag)
                if (value != null) {
                    target.setAttribute(tag, value)
                }
            } else {
                target.setAttribute(tag, null)
            }
        }
        if (policy.cameraRaw) {
            target.setAttribute(
                ExifInterface.TAG_COLOR_SPACE,
                if (colorSpace == ExportColorSpace.SRGB) "1" else "65535"
            )
            target.setAttribute(ExifInterface.TAG_SOFTWARE, SOFTWARE_TAG)
        } else {
            target.setAttribute(ExifInterface.TAG_COLOR_SPACE, null)
            target.setAttribute(ExifInterface.TAG_SOFTWARE, null)
        }

        // 2. Location Info (GPS)
        val gpsTags = PRESERVED_TAGS.filter { it.startsWith("GPS") } + EXTRA_GPS_TAGS
        if (policy.locationInfo) {
            if (source != null) {
                for (tag in gpsTags) {
                    val value = source.getAttribute(tag)
                    if (value != null) target.setAttribute(tag, value)
                }
            }
        } else {
            for (tag in gpsTags) {
                target.setAttribute(tag, null)
            }
        }

        // 3. Copyright & Artist
        if (policy.copyright) {
            val srcArtist = source?.getAttribute(ExifInterface.TAG_ARTIST)
            val srcCopyright = source?.getAttribute(ExifInterface.TAG_COPYRIGHT)
            if (config.customCopyright.isNotBlank()) {
                target.setAttribute(ExifInterface.TAG_COPYRIGHT, config.customCopyright.trim())
                target.setAttribute(
                    ExifInterface.TAG_ARTIST,
                    if (!srcArtist.isNullOrBlank()) srcArtist else config.customCopyright.trim()
                )
            } else {
                if (!srcCopyright.isNullOrBlank()) target.setAttribute(ExifInterface.TAG_COPYRIGHT, srcCopyright)
                if (!srcArtist.isNullOrBlank()) target.setAttribute(ExifInterface.TAG_ARTIST, srcArtist)
            }
        } else {
            target.setAttribute(ExifInterface.TAG_COPYRIGHT, null)
            target.setAttribute(ExifInterface.TAG_ARTIST, null)
        }

        // 4. Title & Caption -> TAG_IMAGE_DESCRIPTION
        if (policy.titleCaption) {
            val combinedDesc = listOf(config.customTitle.trim(), config.customCaption.trim())
                .filter { it.isNotEmpty() }
                .joinToString(" - ")
            if (combinedDesc.isNotEmpty()) {
                target.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, combinedDesc)
            } else {
                val srcDesc = source?.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)
                if (!srcDesc.isNullOrBlank() && !srcDesc.startsWith(RECIPE_COMMENT_PREFIX)) {
                    target.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, srcDesc)
                }
            }
        } else {
            target.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, null)
        }

        // 5. Keywords -> TAG_USER_COMMENT (when not overwritten by recipe JSON)
        if (policy.keywords) {
            if (config.customKeywords.isNotBlank()) {
                target.setAttribute(ExifInterface.TAG_USER_COMMENT, "Keywords: ${config.customKeywords.trim()}")
            } else {
                val srcComment = source?.getAttribute(ExifInterface.TAG_USER_COMMENT)
                if (!srcComment.isNullOrBlank() && !srcComment.startsWith(RECIPE_COMMENT_PREFIX)) {
                    target.setAttribute(ExifInterface.TAG_USER_COMMENT, srcComment)
                }
            }
        } else {
            target.setAttribute(ExifInterface.TAG_USER_COMMENT, null)
        }
    }

    /**
     * Embeds the EditRecipe into standard metadata fields.
     */
    fun embedRecipe(
        target: ExifInterface,
        recipe: EditRecipe,
        config: ExportConfig? = null,
        signedC2pa: C2paSignedManifest? = null
    ) {
        if (config == null) {
            val recipeJson = Json.encodeToString(recipe)
            target.setAttribute(ExifInterface.TAG_USER_COMMENT, "$RECIPE_COMMENT_PREFIX$recipeJson")
            target.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, "$RECIPE_COMMENT_PREFIX$recipeJson")
            val xmpPacket = buildXmpPacket(recipe)
            try {
                target.setAttribute(ExifInterface.TAG_XMP, xmpPacket)
            } catch (e: Exception) {
                android.util.Log.w("ExportMetadataWriter", "Default XMP recipe write failed: ${e.message}")
            }
            return
        }

        val policy = resolvePolicy(config)
        if (policy.cameraRaw) {
            val recipeJson = Json.encodeToString(recipe)
            target.setAttribute(ExifInterface.TAG_USER_COMMENT, "$RECIPE_COMMENT_PREFIX$recipeJson")
            if (policy.titleCaption &&
                config.customTitle.isBlank() &&
                config.customCaption.isBlank() &&
                target.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION).isNullOrBlank()
            ) {
                target.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, "$RECIPE_COMMENT_PREFIX$recipeJson")
            }
        }

        val xmpPacket = buildXmpPacket(recipe, config, signedC2pa)
        try {
            target.setAttribute(ExifInterface.TAG_XMP, xmpPacket.ifBlank { null })
        } catch (e: Exception) {
            android.util.Log.w("ExportMetadataWriter", "Configured XMP recipe write failed: ${e.message}")
        }
        if (config.includeContentCredentials && target.getAttribute(ExifInterface.TAG_COPYRIGHT).isNullOrBlank()) {
            target.setAttribute(
                ExifInterface.TAG_COPYRIGHT,
                config.customCopyright.ifBlank { "Content Credentials (StudioRAW 1.0)" }
            )
        }
    }

    /**
     * Extracts an embedded EditRecipe from an image file if present.
     */
    fun extractRecipe(file: File): EditRecipe? {
        val exif = ExifInterface(file.absolutePath)
        return extractRecipe(exif)
    }

    /**
     * Extracts an embedded EditRecipe from an InputStream if present.
     */
    fun extractRecipe(inputStream: InputStream): EditRecipe? {
        val exif = ExifInterface(inputStream)
        return extractRecipe(exif)
    }

    /**
     * Extracts an embedded EditRecipe from an ExifInterface instance.
     */
    fun extractRecipe(exif: ExifInterface): EditRecipe? {
        val comment = exif.getAttribute(ExifInterface.TAG_USER_COMMENT)
        if (comment != null && comment.startsWith(RECIPE_COMMENT_PREFIX)) {
            val json = comment.removePrefix(RECIPE_COMMENT_PREFIX)
            return runCatching { Json.decodeFromString<EditRecipe>(json) }.getOrNull()
        }

        val desc = exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)
        if (desc != null && desc.startsWith(RECIPE_COMMENT_PREFIX)) {
            val json = desc.removePrefix(RECIPE_COMMENT_PREFIX)
            return runCatching { Json.decodeFromString<EditRecipe>(json) }.getOrNull()
        }

        // 3. Adobe Camera Raw XMP packet extraction (from Adobe Lightroom or CleanLightroom)
        val xmp = exif.getAttribute(ExifInterface.TAG_XMP)
        if (xmp != null && xmp.contains("crs:")) {
            return runCatching { com.cleanlr.storage.AcrXmpConverter.fromXmp(xmp) }.getOrNull()
        }

        return null
    }

    /**
     * Builds an authentic Adobe Camera Raw Settings (CRS) XMP packet,
     * optionally enriched with Dublin Core / IPTC Extension metadata per [config].
     */
    fun buildXmpPacket(
        recipe: EditRecipe,
        config: ExportConfig? = null,
        signedC2pa: C2paSignedManifest? = null
    ): String {
        if (config == null) {
            return com.cleanlr.storage.AcrXmpConverter.toXmp(recipe)
        }
        val policy = resolvePolicy(config)
        val extraNodes = buildExtraXmpNodes(config, policy, signedC2pa)

        if (!policy.cameraRaw) {
            return wrapXmpDescription(extraNodes)
        }

        val baseXmp = com.cleanlr.storage.AcrXmpConverter.toXmp(recipe)
        if (extraNodes.isEmpty()) return baseXmp

        val withNamespaces = baseXmp.replace(
            "xmlns:crs=\"http://ns.adobe.com/camera-raw-settings/1.0/\"",
            "xmlns:crs=\"http://ns.adobe.com/camera-raw-settings/1.0/\"\n          xmlns:dc=\"http://purl.org/dc/elements/1.1/\"\n          xmlns:Iptc4xmpExt=\"http://iptc.org/std/Iptc4xmpExt/2008-02-29/\"\n          xmlns:c2pa=\"http://c2pa.org/ns/\""
        )
        return withNamespaces.replace(
            "</rdf:Description>",
            "$extraNodes\n        </rdf:Description>"
        )
    }

    private fun buildMetadataOnlyXmpPacket(
        config: ExportConfig,
        signedC2pa: C2paSignedManifest? = null
    ): String {
        val policy = resolvePolicy(config)
        val extraNodes = buildExtraXmpNodes(config, policy, signedC2pa)
        return if (extraNodes.isEmpty()) "" else wrapXmpDescription(extraNodes)
    }

    private fun buildExtraXmpNodes(
        config: ExportConfig,
        policy: EffectiveMetadataPolicy,
        signedC2pa: C2paSignedManifest? = null
    ): String {
        val sb = StringBuilder()
        if (policy.copyright && config.customCopyright.isNotBlank()) {
            sb.append("\n          <dc:rights><rdf:Alt><rdf:li xml:lang=\"x-default\">")
                .append(escapeXml(config.customCopyright.trim()))
                .append("</rdf:li></rdf:Alt></dc:rights>")
        }
        if (policy.titleCaption && config.customTitle.isNotBlank()) {
            sb.append("\n          <dc:title><rdf:Alt><rdf:li xml:lang=\"x-default\">")
                .append(escapeXml(config.customTitle.trim()))
                .append("</rdf:li></rdf:Alt></dc:title>")
        }
        if (policy.titleCaption && config.customCaption.isNotBlank()) {
            sb.append("\n          <dc:description><rdf:Alt><rdf:li xml:lang=\"x-default\">")
                .append(escapeXml(config.customCaption.trim()))
                .append("</rdf:li></rdf:Alt></dc:description>")
        }
        if (policy.keywords && config.customKeywords.isNotBlank()) {
            val kwList = config.customKeywords.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (kwList.isNotEmpty()) {
                sb.append("\n          <dc:subject><rdf:Bag>")
                kwList.forEach { kw -> sb.append("<rdf:li>").append(escapeXml(kw)).append("</rdf:li>") }
                sb.append("</rdf:Bag></dc:subject>")
            }
        }
        if (policy.personInfo && config.customPersonInfo.isNotBlank()) {
            val personList = config.customPersonInfo.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (personList.isNotEmpty()) {
                sb.append("\n          <Iptc4xmpExt:PersonInImage><rdf:Bag>")
                personList.forEach { person -> sb.append("<rdf:li>").append(escapeXml(person)).append("</rdf:li>") }
                sb.append("</rdf:Bag></Iptc4xmpExt:PersonInImage>")
            }
        }
        if (config.includeContentCredentials) {
            val manifest = signedC2pa
            if (manifest != null) {
                sb.append("\n          <c2pa:claimGenerator>").append(escapeXml(manifest.claimGenerator)).append("</c2pa:claimGenerator>")
                sb.append("\n          <c2pa:instanceID>").append(escapeXml(manifest.instanceId)).append("</c2pa:instanceID>")
                sb.append("\n          <c2pa:algorithm>").append(escapeXml(manifest.algorithm)).append("</c2pa:algorithm>")
                sb.append("\n          <c2pa:assetSha256>").append(escapeXml(manifest.assetSha256Hex)).append("</c2pa:assetSha256>")
                sb.append("\n          <c2pa:manifestDigest>").append(escapeXml(manifest.manifestDigestHex)).append("</c2pa:manifestDigest>")
                sb.append("\n          <c2pa:signature>").append(escapeXml(manifest.signatureBase64)).append("</c2pa:signature>")
            } else {
                sb.append("\n          <c2pa:claimGenerator>StudioRAW 1.0</c2pa:claimGenerator>")
                sb.append("\n          <c2pa:assertions>Non-Destructive Develop Edit, On-Device Provenance</c2pa:assertions>")
            }
        }
        return sb.toString()
    }

    private fun wrapXmpDescription(extraNodes: String): String {
        if (extraNodes.isEmpty()) return ""
        return """
            <x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="Adobe XMP Core 7.0-c000">
              <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                <rdf:Description rdf:about=""
                  xmlns:dc="http://purl.org/dc/elements/1.1/"
                  xmlns:Iptc4xmpExt="http://iptc.org/std/Iptc4xmpExt/2008-02-29/"
                  xmlns:c2pa="http://c2pa.org/ns/">$extraNodes
                </rdf:Description>
              </rdf:RDF>
            </x:xmpmeta>
        """.trimIndent()
    }

    private fun escapeXml(input: String): String = input
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
