package top.maimaioo.cnbapp.android.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** home-preferences-v1；配置仅发送给签发账号会话的 Auth-Service。 */
@Serializable
data class HomeRemoteState(
    val initialized: Boolean,
    @SerialName("schema_version") val schemaVersion: Int,
    val revision: Long,
    @SerialName("updated_at_ms") val updatedAtMillis: Long?,
    val layout: String,
    @SerialName("pinned_paths") val pinnedPaths: List<String>,
    @SerialName("removal_revisions") val removalRevisions: Map<String, Long>,
) {
    fun validated(): HomeRemoteState = apply {
        require(schemaVersion == 1 && revision in 0..MAX_HOME_REVISION)
        require(layout == "cards" || layout == "compact")
        require(pinnedPaths.size <= 100 && pinnedPaths.distinct().size == pinnedPaths.size)
        require(pinnedPaths.all(::validHomePath) && removalRevisions.keys.all(::validHomePath))
        require(removalRevisions.values.all { it in 1..revision })
        require(if (initialized) revision >= 1 && updatedAtMillis != null else
            revision == 0L && pinnedPaths.isEmpty() && removalRevisions.isEmpty() && updatedAtMillis == null)
    }
    override fun toString() = "HomeRemoteState(revision=$revision, redacted)"
}

const val MAX_HOME_REVISION = 9_007_199_254_740_991L

fun validHomePath(path: String): Boolean {
    val segments = path.split('/')
    return path.toByteArray(Charsets.UTF_8).size <= 512 && segments.size in 2..16 &&
        segments.all { it != "." && it != ".." && it.matches(Regex("[\\p{L}\\p{Nd}._-]+")) }
}

@Serializable
data class HomeOperation(
    val type: String,
    val path: String? = null,
    val paths: List<String>? = null,
    val layout: String? = null,
    @SerialName("expected_removal_revision") val expectedRemovalRevision: Long? = null,
) {
    override fun toString() = "HomeOperation(type=$type, redacted)"
}

@Serializable
data class HomeMutation(
    @SerialName("schema_version") val schemaVersion: Int = 1,
    @SerialName("base_revision") val baseRevision: Long,
    @SerialName("mutation_id") val mutationId: String,
    val operations: List<HomeOperation>,
) {
    override fun toString() = "HomeMutation(redacted)"
}

@Serializable
data class HomeMutationResult(
    @SerialName("applied_revision") val appliedRevision: Long,
    val state: HomeRemoteState,
)

@Serializable
data class HomeSyncErrorBody(
    val error: String,
    val state: HomeRemoteState? = null,
    @SerialName("conflict_paths") val conflictPaths: List<String> = emptyList(),
)
