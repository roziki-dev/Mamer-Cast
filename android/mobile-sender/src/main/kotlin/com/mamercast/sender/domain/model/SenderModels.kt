package com.mamercast.sender.domain.model

data class DiscoveredTv(
    val serviceName: String,
    val host: String,
    val port: Int,
)

sealed interface CastState {
    data object Idle : CastState
    data class Connecting(val target: String) : CastState
    data class Streaming(val target: String, val rttMs: Long?) : CastState
    data class Error(val message: String) : CastState
}
