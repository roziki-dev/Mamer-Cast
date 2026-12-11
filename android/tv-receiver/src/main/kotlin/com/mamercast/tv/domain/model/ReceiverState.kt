package com.mamercast.tv.domain.model

sealed interface ReceiverState {
    data class Standby(
        val deviceName: String,
        val address: String,
        val statusMessage: String,
        val qrPayload: String? = null,
    ) : ReceiverState

    data class Streaming(
        val senderLabel: String,
        val videoWidth: Int,
        val videoHeight: Int,
        val fps: Int,
    ) : ReceiverState
}
