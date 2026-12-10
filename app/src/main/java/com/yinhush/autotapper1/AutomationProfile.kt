package com.yinhush.autotapper1

data class AutomationProfile(
    val id: String,
    val name: String,
    val points: List<TapPoint>,
    val intervalMs: Long,
    val randomExtraMs: Long,
    val repeatCount: Int
)
