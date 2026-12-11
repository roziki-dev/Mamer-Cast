package com.mamercast.tv.domain.model

data class TvSettings(
    val autoStartOnBoot: Boolean = true,
    val runInBackground: Boolean = true,
)
