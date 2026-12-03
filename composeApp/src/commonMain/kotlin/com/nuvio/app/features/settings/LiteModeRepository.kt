package com.nuvio.app.features.settings

import com.nuvio.app.features.details.MetaScreenSettingsRepository
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal expect object LiteModeStorage {
    fun load(profileId: Int): String?
    fun save(profileId: Int, payload: String?)
}

/**
 * Lite mode (per profile): turns off the heavier visuals — background trailers, the moving
 * cinematic backdrop, poster transitions and the home hero — after saving what they were.
 * Turning it off puts back exactly what was saved.
 */
object LiteModeRepository {
    @Serializable
    private data class Saved(
        val heroTrailerPlayback: Boolean,
        val cinematicBackground: Boolean,
        val posterTransitionEnabled: Boolean,
        val homeHeroEnabled: Boolean,
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()
    private var loadedFor: Int? = null

    fun ensureLoaded() {
        val profile = ProfileRepository.activeProfileId
        if (loadedFor == profile) return
        loadedFor = profile
        _enabled.value = LiteModeStorage.load(profile) != null
    }

    fun setEnabled(on: Boolean) {
        ensureLoaded()
        if (on == _enabled.value) return
        val profile = ProfileRepository.activeProfileId
        MetaScreenSettingsRepository.ensureLoaded()
        if (on) {
            val meta = MetaScreenSettingsRepository.uiState.value
            val saved = Saved(
                heroTrailerPlayback = meta.heroTrailerPlayback,
                cinematicBackground = meta.cinematicBackground,
                posterTransitionEnabled = meta.posterTransitionEnabled,
                homeHeroEnabled = HomeCatalogSettingsRepository.snapshot().heroEnabled,
            )
            LiteModeStorage.save(profile, json.encodeToString(Saved.serializer(), saved))
            MetaScreenSettingsRepository.setHeroTrailerPlayback(false)
            MetaScreenSettingsRepository.setCinematicBackground(false)
            MetaScreenSettingsRepository.setPosterTransitionEnabled(false)
            HomeCatalogSettingsRepository.setHeroEnabled(false)
        } else {
            val saved = LiteModeStorage.load(profile)?.let {
                runCatching { json.decodeFromString(Saved.serializer(), it) }.getOrNull()
            }
            if (saved != null) {
                MetaScreenSettingsRepository.setHeroTrailerPlayback(saved.heroTrailerPlayback)
                MetaScreenSettingsRepository.setCinematicBackground(saved.cinematicBackground)
                MetaScreenSettingsRepository.setPosterTransitionEnabled(saved.posterTransitionEnabled)
                HomeCatalogSettingsRepository.setHeroEnabled(saved.homeHeroEnabled)
            }
            LiteModeStorage.save(profile, null)
        }
        _enabled.value = on
    }
}
