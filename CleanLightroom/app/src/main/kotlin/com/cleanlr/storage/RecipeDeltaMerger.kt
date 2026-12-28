package com.cleanlr.storage

import com.cleanlr.model.EditRecipe

/**
 * Beat-Lightroom BYOS Sync Engine: Deterministic 3-Way Field-Level Recipe Conflict Merger.
 *
 * When the same photo is edited offline on two devices (e.g., Exposure on Phone + Color Grading
 * on Tablet), a naive Last-Write-Wins overwrite destroys one device's edits. [RecipeDeltaMerger]
 * compares each non-destructive section against [base] and preserves non-overlapping changes
 * from both [local] and [remote], falling back to the newer [updatedAt] timestamp only when
 * the exact same section was modified on both devices.
 */
object RecipeDeltaMerger {

    data class MergeResult(
        val merged: EditRecipe,
        val hadSectionConflicts: Boolean,
        val mergedSectionsFromRemote: List<String>
    )

    fun merge(base: EditRecipe, local: EditRecipe, remote: EditRecipe): MergeResult {
        val preferRemoteOnConflict = remote.updatedAt >= local.updatedAt
        var conflicts = false
        val fromRemote = mutableListOf<String>()

        fun <T> pick(sectionName: String, b: T, l: T, r: T): T {
            val localChanged = l != b
            val remoteChanged = r != b
            return when {
                !localChanged && !remoteChanged -> l
                localChanged && !remoteChanged -> l
                !localChanged && remoteChanged -> {
                    fromRemote.add(sectionName)
                    r
                }
                l == r -> l
                else -> {
                    conflicts = true
                    if (preferRemoteOnConflict) {
                        fromRemote.add(sectionName)
                        r
                    } else {
                        l
                    }
                }
            }
        }

        val merged = local.copy(
            updatedAt = maxOf(local.updatedAt, remote.updatedAt),
            isHdrEnabled = pick("hdr", base.isHdrEnabled, local.isHdrEnabled, remote.isHdrEnabled),
            hdrLimitEv = pick("hdrLimitEv", base.hdrLimitEv, local.hdrLimitEv, remote.hdrLimitEv),
            basic = pick("basic", base.basic, local.basic, remote.basic),
            effects = pick("effects", base.effects, local.effects, remote.effects),
            detail = pick("detail", base.detail, local.detail, remote.detail),
            curves = pick("curves", base.curves, local.curves, remote.curves),
            hsl = pick("hsl", base.hsl, local.hsl, remote.hsl),
            colorGrading = pick("colorGrading", base.colorGrading, local.colorGrading, remote.colorGrading),
            masks = pick("masks", base.masks, local.masks, remote.masks),
            crop = pick("crop", base.crop, local.crop, remote.crop),
            blur = pick("blur", base.blur, local.blur, remote.blur),
            optics = pick("optics", base.optics, local.optics, remote.optics),
            profile = pick("profile", base.profile, local.profile, remote.profile),
            profileAmount = pick("profileAmount", base.profileAmount, local.profileAmount, remote.profileAmount),
            isBlackAndWhite = pick("isBlackAndWhite", base.isBlackAndWhite, local.isBlackAndWhite, remote.isBlackAndWhite),
            grayMixer = pick("grayMixer", base.grayMixer, local.grayMixer, remote.grayMixer),
            pointColor = pick("pointColor", base.pointColor, local.pointColor, remote.pointColor)
        ).syncLegacyFields()

        return MergeResult(
            merged = merged,
            hadSectionConflicts = conflicts,
            mergedSectionsFromRemote = fromRemote
        )
    }
}
