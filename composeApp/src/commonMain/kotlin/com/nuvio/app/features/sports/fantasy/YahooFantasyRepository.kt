package com.nuvio.app.features.sports.fantasy

import com.nuvio.app.core.backup.KableKillersBackup
import com.nuvio.app.core.backup.KableKillersYahooNoDeviceKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Yahoo Fantasy Football for the Sports Hub. Everything goes through the Kable Killers backup
 * Worker with this phone's own device key: the Worker keeps this device's Yahoo sign-in, so each
 * phone links its own Yahoo account and the app never holds Yahoo keys.
 */
object YahooFantasyRepository {
    data class State(
        /** Last summary that loaded; kept when a later refresh fails. */
        val summary: YahooFantasySummary? = null,
        val loading: Boolean = false,
        /** Waiting for the Yahoo sign-in started on this phone. */
        val connecting: Boolean = false,
        val signInUrl: String? = null,
        val message: String? = null,
        val needsKableKillersSignIn: Boolean = false,
        val selectedTeam: String? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private val refreshLock = Mutex()
    private var pollJob: Job? = null
    private var connectState: String? = null
    private var connectExpiresAtMs: Long = 0

    private fun now() = kotlin.time.Clock.System.now().toEpochMilliseconds()

    fun refresh() {
        scope.launch { refreshNow() }
    }

    suspend fun refreshNow() = refreshLock.withLock {
        if (!KableKillersBackup.hasDeviceKeyNow()) {
            _state.update { it.copy(needsKableKillersSignIn = true, loading = false) }
            return@withLock
        }
        _state.update { it.copy(loading = true, needsKableKillersSignIn = false) }
        try {
            val summary = YahooFantasyParser.parse(KableKillersBackup.yahooSummary(_state.value.selectedTeam))
            _state.update {
                it.copy(
                    summary = summary,
                    loading = false,
                    message = null,
                    selectedTeam = if (summary.connected) summary.myTeam?.teamKey?.takeIf { k -> k.isNotBlank() } ?: it.selectedTeam else null,
                )
            }
        } catch (e: CancellationException) {
            _state.update { it.copy(loading = false) }
            throw e
        } catch (e: KableKillersYahooNoDeviceKey) {
            _state.update { it.copy(loading = false, needsKableKillersSignIn = true) }
        } catch (e: Throwable) {
            // Show what the server said (e.g. Yahoo's error) so a failure can be traced.
            val detail = (e as? com.nuvio.app.core.backup.KableKillersBackupException)?.let { "${it.message} (HTTP ${it.status})" }
                ?: e.message?.takeIf { it.isNotBlank() }
            _state.update { it.copy(loading = false, message = "Couldn't update" + (detail?.let { d -> ": $d" } ?: "")) }
        }
    }

    /** Starts a Yahoo sign-in; returns the link to open in the browser, or null (message set). */
    suspend fun startConnect(): String? {
        if (!KableKillersBackup.hasDeviceKeyNow()) {
            _state.update { it.copy(needsKableKillersSignIn = true) }
            return null
        }
        return try {
            val response = KableKillersBackup.yahooStart()
            val stateToken = response.text("state")
            val url = response.text("url")
            if (stateToken == null || url == null) {
                _state.update { it.copy(message = "Couldn't start Yahoo sign-in") }
                return null
            }
            val expiresIn = response.text("expires_in")?.toDoubleOrNull()?.toLong() ?: 900L
            connectState = stateToken
            connectExpiresAtMs = now() + expiresIn * 1000
            _state.update { it.copy(connecting = true, signInUrl = url, message = null) }
            startPolling()
            url
        } catch (e: CancellationException) {
            throw e
        } catch (e: KableKillersYahooNoDeviceKey) {
            _state.update { it.copy(needsKableKillersSignIn = true) }
            null
        } catch (e: Throwable) {
            _state.update { it.copy(message = "Couldn't start Yahoo sign-in") }
            null
        }
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (connectState != null) {
                delay(3_000)
                pollOnce()
            }
        }
    }

    /** Checks the sign-in right away (the app just came back from the browser). */
    fun pollNow() {
        if (connectState == null) return
        scope.launch { pollOnce() }
    }

    private val pollLock = Mutex()

    private suspend fun pollOnce() = pollLock.withLock {
        val token = connectState ?: return@withLock
        if (now() > connectExpiresAtMs + 5_000) {
            finishConnect("The Yahoo sign-in link expired. Tap Connect Yahoo to try again.")
            return@withLock
        }
        val status = try {
            val response = KableKillersBackup.yahooPoll(token)
            response.text("status") to response.text("error")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return@withLock // try again on the next tick
        }
        when (status.first) {
            "connected" -> {
                finishConnect(null)
                refreshNow()
            }
            "failed" -> finishConnect(status.second ?: "Yahoo sign-in didn't finish. Try again.")
            "expired" -> finishConnect("The Yahoo sign-in link expired. Tap Connect Yahoo to try again.")
            else -> Unit // waiting
        }
    }

    private fun finishConnect(message: String?) {
        connectState = null
        pollJob?.cancel()
        pollJob = null
        _state.update { it.copy(connecting = false, signInUrl = null, message = message) }
    }

    fun cancelConnect() = finishConnect(null)

    /** Next of this account's teams (when there are several). */
    fun switchTeam() {
        val summary = _state.value.summary ?: return
        val teams = summary.teams
        if (teams.size < 2) return
        val current = _state.value.selectedTeam ?: summary.myTeam?.teamKey
        val index = teams.indexOfFirst { it.teamKey == current }
        val next = teams[(index + 1).mod(teams.size)]
        _state.update { it.copy(selectedTeam = next.teamKey) }
        refresh()
    }

    fun disconnect() {
        scope.launch {
            try {
                KableKillersBackup.yahooDisconnect()
                _state.update { State() }
                refreshNow()
            } catch (e: CancellationException) {
                throw e
            } catch (e: KableKillersYahooNoDeviceKey) {
                _state.update { it.copy(needsKableKillersSignIn = true) }
            } catch (e: Throwable) {
                _state.update { it.copy(message = "Couldn't disconnect Yahoo. Try again.") }
            }
        }
    }

    private fun kotlinx.serialization.json.JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
}
