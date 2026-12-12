package com.nuvio.app.features.tvremote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** State for the phone remote screen. Paired sticks are saved on this phone only. */
object TvRemoteRepository {
    data class State(
        val saved: List<TvDevice> = emptyList(),
        val found: List<TvDevice> = emptyList(),
        val selected: TvDevice? = null,
        val scanning: Boolean = false,
        /** Waiting for the code shown on this TV. */
        val pairing: TvDevice? = null,
        val busy: Boolean = false,
        val message: String? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Key presses go out one at a time, in order. */
    private val keys = Channel<Pair<TvDevice, TvKey>>(capacity = 16)

    init {
        scope.launch {
            for ((device, key) in keys) {
                try {
                    TvRemotePlatform.press(device, key)
                    if (_state.value.message != null) _state.update { it.copy(message = null) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: TvNotPairedException) {
                    _state.update { it.copy(message = "Pair ${device.name} again: tap it below.") }
                } catch (e: Throwable) {
                    _state.update { it.copy(message = "Couldn't reach ${device.name}. Same Wi-Fi? Turn off any VPN on the phone.") }
                }
            }
        }
    }

    fun load() {
        if (!TvRemotePlatform.isSupported) return
        val saved = TvRemotePlatform.savedDevices()
        _state.update { s -> s.copy(saved = saved, selected = s.selected?.takeIf { sel -> saved.any { it.id == sel.id } } ?: saved.firstOrNull()) }
    }

    fun scan() {
        if (_state.value.scanning) return
        _state.update { it.copy(scanning = true, message = null) }
        scope.launch {
            val found = runCatching { TvRemotePlatform.scan(6_000) }.getOrDefault(emptyList())
            _state.update { s ->
                s.copy(
                    scanning = false,
                    found = found.filterNot { f -> s.saved.any { it.id == f.id } },
                    message = if (found.isEmpty()) "No TVs found. Make sure the phone is on the same Wi-Fi as the TV and any VPN on the phone is turned off, or add the TV by its IP address." else null,
                )
            }
        }
    }

    fun addByAddress(address: String) {
        _state.update { it.copy(busy = true, message = null) }
        scope.launch {
            val device = runCatching { TvRemotePlatform.probe(address) }.getOrNull()
            if (device == null) {
                _state.update { it.copy(busy = false, message = "No TV answered at $address. Is a VPN on? Turn it off and try again.") }
            } else {
                _state.update { it.copy(busy = false) }
                choose(device)
            }
        }
    }

    /** Tap a TV: use it if it's paired, otherwise show a code on it to pair. */
    fun choose(device: TvDevice) {
        if (_state.value.saved.any { it.id == device.id }) {
            _state.update { it.copy(selected = device, message = null) }
            return
        }
        _state.update { it.copy(busy = true, message = null) }
        scope.launch {
            try {
                TvRemotePlatform.startPairing(device)
                _state.update { it.copy(busy = false, pairing = device) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(busy = false, message = "Couldn't start pairing with ${device.name}: ${e.message ?: "no answer"}") }
            }
        }
    }

    fun repair(device: TvDevice) {
        TvRemotePlatform.forget(device)
        load()
        choose(device)
    }

    fun submitCode(code: String) {
        val device = _state.value.pairing ?: return
        _state.update { it.copy(busy = true, message = null) }
        scope.launch {
            try {
                TvRemotePlatform.finishPairing(device, code)
                val saved = TvRemotePlatform.savedDevices()
                _state.update { s ->
                    s.copy(busy = false, pairing = null, saved = saved, selected = device, found = s.found.filterNot { it.id == device.id }, message = "Paired with ${device.name}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(busy = false, message = e.message ?: "That code didn't work. Try again.") }
            }
        }
    }

    fun cancelPairing() = _state.update { it.copy(pairing = null, busy = false) }

    fun forget(device: TvDevice) {
        TvRemotePlatform.forget(device)
        _state.update { s -> s.copy(selected = if (s.selected?.id == device.id) null else s.selected) }
        load()
    }

    fun press(key: TvKey) {
        val device = _state.value.selected ?: return
        keys.trySend(device to key)
    }

    fun type(text: String) {
        val device = _state.value.selected ?: return
        scope.launch {
            try {
                TvRemotePlatform.typeText(device, text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(message = "Couldn't type on ${device.name}. Open a search box on the TV first.") }
            }
        }
    }

    fun leave() = TvRemotePlatform.disconnect()
}
