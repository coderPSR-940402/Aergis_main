package com.airgesture.control

/** The same immutable identity is used for display, exports and issue reports. */
internal object BuildInformation {
    val fields = mapOf(
        "Product version" to BuildConfig.PRODUCT_VERSION,
        "Version" to BuildConfig.VERSION_NAME,
        "Channel" to BuildConfig.CHANNEL,
        "Android version code" to BuildConfig.VERSION_CODE.toString(),
        "CI build" to BuildConfig.CI_NUMBER,
        "CI run ID" to BuildConfig.CI_RUN_ID,
        "CI attempt" to BuildConfig.CI_ATTEMPT,
        "Variant" to BuildConfig.BUILD_TYPE,
        "Architecture" to BuildConfig.ARCHITECTURE,
        "Build date (UTC)" to BuildConfig.BUILD_DATE,
        "Source" to BuildConfig.SOURCE_COMMIT,
        "Origin" to BuildConfig.ORIGIN
    )
    val buildUrl = if (BuildConfig.CI_RUN_ID == "unavailable") null else
        "https://github.com/${BuildConfig.REPOSITORY}/actions/runs/${BuildConfig.CI_RUN_ID}/attempts/${BuildConfig.CI_ATTEMPT}"
    val changelogUrl = buildUrl?.let { "$it#user-content-aergis-changelog" }
    val text = fields.entries.joinToString("\n") { "${it.key}: ${it.value}" } +
        (buildUrl?.let { "\n$it" } ?: "")

    // Preserve the original source:code prefix and the collector's 160-character alphabet.
    val devLoopId = listOf(BuildConfig.SOURCE_COMMIT, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME,
        BuildConfig.BUILD_TYPE, BuildConfig.ARCHITECTURE, BuildConfig.CI_NUMBER, BuildConfig.CI_RUN_ID,
        BuildConfig.CI_ATTEMPT, BuildConfig.BUILD_DATE, BuildConfig.ORIGIN)
        .joinToString(":") { if (it == "unavailable") "-" else it.toString() }
}
