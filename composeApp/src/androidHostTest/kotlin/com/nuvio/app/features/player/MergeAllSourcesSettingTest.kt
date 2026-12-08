package com.nuvio.app.features.player

import android.app.Application
import android.content.Context
import com.nuvio.app.core.sync.decodeSyncBoolean
import kotlinx.serialization.json.buildJsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MergeAllSourcesSettingTest {
    @BeforeTest
    fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("nuvio_player_settings", Context.MODE_PRIVATE).edit().clear().commit()
        PlayerSettingsStorage.initialize(context)
        PlayerSettingsRepository.clearLocalState()
    }

    @AfterTest
    fun clearState() {
        PlayerSettingsRepository.clearLocalState()
    }

    @Test
    fun bestTestedLinkAutoPlayIsOnByDefault() {
        PlayerSettingsRepository.ensureLoaded()
        assertEquals(
            com.nuvio.app.features.streams.StreamAutoPlayMode.BEST_TESTED,
            PlayerSettingsRepository.uiState.value.streamAutoPlayMode,
        )
    }

    @Test
    fun offByDefaultSurvivesReloadAndTravelsWithProfileOneSettings() {
        PlayerSettingsRepository.ensureLoaded()
        assertEquals(false, PlayerSettingsRepository.uiState.value.mergeAllSources)

        PlayerSettingsRepository.setMergeAllSources(true)
        PlayerSettingsRepository.clearLocalState()
        PlayerSettingsRepository.ensureLoaded()
        assertEquals(true, PlayerSettingsRepository.uiState.value.mergeAllSources)

        // Profile 1's settings blob (what created profiles pull) carries it…
        val payload = PlayerSettingsStorage.exportToSyncPayload()
        assertEquals(true, payload.decodeSyncBoolean("merge_all_sources"))
        // …and applying that blob turns it on, the way a created profile mirrors Profile 1.
        PlayerSettingsStorage.saveMergeAllSources(false)
        PlayerSettingsStorage.replaceFromSyncPayload(payload)
        assertEquals(true, PlayerSettingsStorage.loadMergeAllSources())

        // A blob without it (older Profile 1 setup) goes back to the default: off.
        PlayerSettingsStorage.replaceFromSyncPayload(buildJsonObject {})
        PlayerSettingsRepository.clearLocalState()
        PlayerSettingsRepository.ensureLoaded()
        assertEquals(false, PlayerSettingsRepository.uiState.value.mergeAllSources)
    }
}
