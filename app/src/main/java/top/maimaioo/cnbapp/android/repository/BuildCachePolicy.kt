package top.maimaioo.cnbapp.android.repository

import java.util.Locale

internal const val ACTIVE_BUILD_CACHE_TTL_NANOS = 5_000_000_000L
internal const val TERMINAL_BUILD_DETAILS_CACHE_TTL_NANOS = 600_000_000_000L
internal const val TERMINAL_STAGE_LOG_CACHE_TTL_NANOS = 1_800_000_000_000L

private val terminalBuildStatuses = setOf(
    "success",
    "passed",
    "ok",
    "failed",
    "failure",
    "error",
    "canceled",
    "cancelled",
    "cancel",
    "stopped",
    "skipped",
    "timeout",
    "timed_out",
    "terminated",
)

private val activeBuildStatuses = setOf(
    "created",
    "pending",
    "queued",
    "waiting",
    "triggered",
    "running",
    "building",
    "in_progress",
)

internal fun isTerminalBuildStatus(status: String): Boolean =
    status.trim().lowercase(Locale.ROOT) in terminalBuildStatuses

internal fun isActiveBuildStatus(status: String): Boolean =
    status.trim().lowercase(Locale.ROOT) in activeBuildStatuses

internal fun buildDetailsCacheTtl(status: String): Long =
    if (isTerminalBuildStatus(status)) TERMINAL_BUILD_DETAILS_CACHE_TTL_NANOS
    else ACTIVE_BUILD_CACHE_TTL_NANOS

internal fun stageLogCacheTtl(status: String): Long =
    if (isTerminalBuildStatus(status)) TERMINAL_STAGE_LOG_CACHE_TTL_NANOS
    else ACTIVE_BUILD_CACHE_TTL_NANOS
