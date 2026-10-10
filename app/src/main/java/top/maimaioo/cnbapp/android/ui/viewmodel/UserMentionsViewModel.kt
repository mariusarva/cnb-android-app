package top.maimaioo.cnbapp.android.ui.viewmodel

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import retrofit2.HttpException
import top.maimaioo.cnbapp.android.data.model.User
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import top.maimaioo.cnbapp.android.ui.mentions.isValidCommentUsername
import top.maimaioo.cnbapp.android.utils.parseRetryAfterMillis
import java.util.LinkedHashMap
import java.util.Locale

/** 评论 @ 用户候选；用户查找只在用户明确选择“查找”后发起精确请求。 */
data class UserMentionsState(
    val currentUser: User? = null,
    val users: List<User> = emptyList(),
    val lookupQuery: String? = null,
    val lookupLoading: Boolean = false,
    val lookupError: String? = null,
)

class UserMentionsViewModel(
    private val repository: CNBApiRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(UserMentionsState())
    val state: StateFlow<UserMentionsState> = _state.asStateFlow()

    private val userCache = LinkedHashMap<String, User>(LOOKUP_CACHE_SIZE, 0.75f, true)
    private var currentUserJob: Job? = null
    private var lookupJob: Job? = null
    private var lastRequestAt = 0L
    private var retryAllowedAt = 0L

    /** 首次成功后在当前 ViewModel 生命周期内复用当前账号，避免打开每个评论框都请求。 */
    fun loadCurrentUser() {
        if (_state.value.currentUser != null || currentUserJob?.isActive == true) return
        currentUserJob = viewModelScope.launch {
            try {
                val user = repository.getCurrentUser()
                if (user.username.isNotBlank()) {
                    _state.value = _state.value.copy(
                        currentUser = user,
                        users = mergeUsers(user, _state.value.users),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // 当前用户加载失败不覆盖用户主动查找的提示；下次展开时仍可重试。
            }
        }
    }

    /**
     * 精确查找一个用户名。输入变化不会自动发请求；新查找会取消上一次未完成的请求。
     * 查询结果按用户名缓存，缓存上限为 30 个成功结果。
     */
    fun search(username: String) {
        val query = username.trim()
        lookupJob?.cancel()
        _state.value = _state.value.copy(
            lookupQuery = query,
            lookupLoading = false,
            lookupError = null,
        )
        if (!isValidCommentUsername(query)) {
            _state.value = _state.value.copy(lookupError = "请输入有效的用户名")
            return
        }

        val key = query.lowercase(Locale.ROOT)
        userCache[key]?.let { cached ->
            _state.value = _state.value.copy(
                users = mergeUsers(_state.value.currentUser, _state.value.users + cached),
            )
            return
        }

        lookupJob = viewModelScope.launch {
            try {
                waitForRequestSlot()
                if (_state.value.lookupQuery != query) return@launch
                _state.value = _state.value.copy(lookupLoading = true, lookupError = null)
                lastRequestAt = SystemClock.elapsedRealtime()
                val user = repository.getUser(query)
                userCache[key] = user
                while (userCache.size > LOOKUP_CACHE_SIZE) {
                    userCache.remove(userCache.entries.first().key)
                }
                if (_state.value.lookupQuery == query) {
                    _state.value = _state.value.copy(
                        users = mergeUsers(_state.value.currentUser, userCache.values.toList()),
                        lookupLoading = false,
                        lookupError = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (error is HttpException && error.code() == HTTP_TOO_MANY_REQUESTS) {
                    val retry = parseRetryAfterMillis(error.response()?.headers()?.get("Retry-After"))
                        ?: DEFAULT_RATE_LIMIT_DELAY_MILLIS
                    val now = SystemClock.elapsedRealtime()
                    retryAllowedAt = maxTimestamp(retryAllowedAt, safeAdd(now, retry))
                }
                if (_state.value.lookupQuery == query) {
                    _state.value = _state.value.copy(
                        lookupLoading = false,
                        lookupError = lookupErrorMessage(error),
                    )
                }
            }
        }
    }

    fun clear() {
        currentUserJob?.cancel()
        lookupJob?.cancel()
        currentUserJob = null
        lookupJob = null
        userCache.clear()
        lastRequestAt = 0L
        retryAllowedAt = 0L
        _state.value = UserMentionsState()
    }

    override fun onCleared() {
        currentUserJob?.cancel()
        lookupJob?.cancel()
        super.onCleared()
    }

    private suspend fun waitForRequestSlot() {
        val now = SystemClock.elapsedRealtime()
        val minimumAt = safeAdd(lastRequestAt, MINIMUM_REQUEST_INTERVAL_MILLIS)
        val waitMillis = maxTimestamp(minimumAt, retryAllowedAt) - now
        if (waitMillis > 0L) delay(waitMillis)
    }

    private fun mergeUsers(current: User?, users: List<User>): List<User> =
        listOfNotNull(current).plus(users)
            .filter { isValidCommentUsername(it.username) }
            .distinctBy { it.username.lowercase(Locale.ROOT) }

    private fun lookupErrorMessage(error: Exception): String = when {
        error is HttpException && error.code() == 404 -> "未找到该用户"
        error is HttpException && error.code() == HTTP_TOO_MANY_REQUESTS -> "请求过于频繁，请稍后重试"
        error is HttpException -> "查找用户失败（HTTP ${error.code()}）"
        else -> "查找用户失败，请稍后重试"
    }
}

class UserMentionsViewModelFactory(
    private val repository: CNBApiRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        UserMentionsViewModel(repository) as T
}

private const val LOOKUP_CACHE_SIZE = 30
private const val MINIMUM_REQUEST_INTERVAL_MILLIS = 3_000L
private const val DEFAULT_RATE_LIMIT_DELAY_MILLIS = 30_000L
private const val HTTP_TOO_MANY_REQUESTS = 429

private fun safeAdd(left: Long, right: Long): Long =
    if (right > 0L && left > Long.MAX_VALUE - right) Long.MAX_VALUE else left + right

private fun maxTimestamp(left: Long, right: Long): Long = maxOf(left, right)
