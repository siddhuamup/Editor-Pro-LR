package com.cleanlr.ui.editor.state

import android.content.SharedPreferences
import com.cleanlr.engine.stage.Film3dLut
import com.cleanlr.preset.Preset
import com.cleanlr.preset.PresetManager
import com.cleanlr.profile.ProfileItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Modular State Holder for Presets, Creative Profiles, Favorites, and 3D Film LUTs with SharedPreferences persistence.
 */
class EditorPresetProfileStateHolder(
    private val editorPrefs: SharedPreferences,
    private val prefsJson: Json
) {
    private companion object {
        const val KEY_USER_PRESET_GROUPS = "vm_user_preset_groups"
        const val KEY_HIDDEN_PRESET_GROUPS = "vm_hidden_preset_groups"
        const val KEY_CUSTOM_PRESETS = "vm_custom_presets"
        const val KEY_FAVORITE_PROFILES = "vm_favorite_profile_ids"
        const val KEY_CUSTOM_PROFILES = "vm_custom_profiles"
    }

    internal val _userPresetGroups = MutableStateFlow<List<String>>(emptyList())
    val userPresetGroups: StateFlow<List<String>> = _userPresetGroups.asStateFlow()

    internal val _hiddenPresetGroups = MutableStateFlow<Set<String>>(emptySet())
    val hiddenPresetGroups: StateFlow<Set<String>> = _hiddenPresetGroups.asStateFlow()

    val presetGroups: List<String>
        get() = (listOf("All") + PresetManager.getGroups() + listOf("User Presets") + _userPresetGroups.value).distinct()

    internal val _selectedPresetGroup = MutableStateFlow("All")
    val selectedPresetGroup: StateFlow<String> = _selectedPresetGroup.asStateFlow()

    internal val _customPresets = MutableStateFlow<List<Preset>>(emptyList())
    val customPresets: StateFlow<List<Preset>> = _customPresets.asStateFlow()

    internal val _allPresets = MutableStateFlow<List<Preset>>(PresetManager.ALL_PRESETS)
    val allPresets: StateFlow<List<Preset>> = _allPresets.asStateFlow()

    internal val _favoriteProfileIds = MutableStateFlow<Set<String>>(emptySet())
    val favoriteProfileIds: StateFlow<Set<String>> = _favoriteProfileIds.asStateFlow()

    internal val _customProfiles = MutableStateFlow<List<ProfileItem>>(emptyList())
    val customProfiles: StateFlow<List<ProfileItem>> = _customProfiles.asStateFlow()

    internal val _activePreset = MutableStateFlow<Preset?>(null)
    val activePreset: StateFlow<Preset?> = _activePreset.asStateFlow()

    internal val _presetAmount = MutableStateFlow(100.0f)
    val presetAmount: StateFlow<Float> = _presetAmount.asStateFlow()

    internal val _activeFilm3dLut = MutableStateFlow(Film3dLut.NONE)
    val activeFilm3dLut: StateFlow<Film3dLut> = _activeFilm3dLut.asStateFlow()

    internal val _film3dLutIntensity = MutableStateFlow(1.0f)
    val film3dLutIntensity: StateFlow<Float> = _film3dLutIntensity.asStateFlow()

    fun loadPersistedMetadata() {
        runCatching {
            editorPrefs.getString(KEY_USER_PRESET_GROUPS, null)?.let { raw ->
                _userPresetGroups.value = prefsJson.decodeFromString<List<String>>(raw)
            }
        }
        runCatching {
            editorPrefs.getString(KEY_HIDDEN_PRESET_GROUPS, null)?.let { raw ->
                _hiddenPresetGroups.value = prefsJson.decodeFromString<Set<String>>(raw)
            }
        }
        runCatching {
            editorPrefs.getString(KEY_CUSTOM_PRESETS, null)?.let { raw ->
                _customPresets.value = prefsJson.decodeFromString<List<Preset>>(raw)
            }
        }
        runCatching {
            editorPrefs.getString(KEY_FAVORITE_PROFILES, null)?.let { raw ->
                _favoriteProfileIds.value = prefsJson.decodeFromString<Set<String>>(raw)
            }
        }
        runCatching {
            editorPrefs.getString(KEY_CUSTOM_PROFILES, null)?.let { raw ->
                _customProfiles.value = prefsJson.decodeFromString<List<ProfileItem>>(raw)
            }
        }
        _allPresets.value = PresetManager.ALL_PRESETS + _customPresets.value
    }

    fun persistUserPresetGroups() {
        editorPrefs.edit().putString(KEY_USER_PRESET_GROUPS, prefsJson.encodeToString(_userPresetGroups.value)).apply()
    }

    fun persistHiddenPresetGroups() {
        editorPrefs.edit().putString(KEY_HIDDEN_PRESET_GROUPS, prefsJson.encodeToString(_hiddenPresetGroups.value)).apply()
    }

    fun persistCustomPresets() {
        editorPrefs.edit().putString(KEY_CUSTOM_PRESETS, prefsJson.encodeToString(_customPresets.value)).apply()
    }

    fun persistFavoriteProfiles() {
        editorPrefs.edit().putString(KEY_FAVORITE_PROFILES, prefsJson.encodeToString(_favoriteProfileIds.value)).apply()
    }

    fun persistCustomProfiles() {
        editorPrefs.edit().putString(KEY_CUSTOM_PROFILES, prefsJson.encodeToString(_customProfiles.value)).apply()
    }
}
