package com.nuvio.app.features.tvremote

/** A streaming stick the phone remote can control. */
enum class TvKind { GoogleTv, FireTv }

data class TvDevice(
    val name: String,
    val host: String,
    val kind: TvKind,
) {
    val id: String get() = "${kind.name}@$host"
    val kindLabel: String get() = if (kind == TvKind.GoogleTv) "onn / Google TV" else "Fire TV"
}

enum class TvKey {
    Up, Down, Left, Right, Ok,
    Back, Home, Menu,
    PlayPause, Rewind, FastForward,
    VolumeUp, VolumeDown, Mute,
    Power,
    Delete,
}

/** Phone-as-remote for onn/Google TV (Android TV Remote pairing code) and Fire TV (Fire TV app PIN). */
expect object TvRemotePlatform {
    val isSupported: Boolean

    /** Sticks found on this Wi-Fi within [millis]. */
    suspend fun scan(millis: Long): List<TvDevice>

    /** Looks at one address (typed in by hand) and works out which kind of stick it is. */
    suspend fun probe(host: String): TvDevice?

    /** Shows a pairing code / PIN on the TV. */
    suspend fun startPairing(device: TvDevice)

    /** Finishes pairing with the code shown on the TV; throws if it's wrong. */
    suspend fun finishPairing(device: TvDevice, code: String)

    fun savedDevices(): List<TvDevice>
    fun forget(device: TvDevice)

    /** Throws [TvNotPairedException] when the stick needs pairing (again). */
    suspend fun press(device: TvDevice, key: TvKey)
    suspend fun typeText(device: TvDevice, text: String)

    fun disconnect()
}

class TvNotPairedException(message: String = "Pair with this TV first") : Exception(message)
