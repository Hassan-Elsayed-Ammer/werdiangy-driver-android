package org.traccar.client

sealed class ServerConnectionState {
    data object Connected : ServerConnectionState()
    data object Connecting : ServerConnectionState()
    data object Disconnected : ServerConnectionState()
    data object LocationDisabled : ServerConnectionState()
}