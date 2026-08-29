package app.flow.mobile

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.flow.mobile.data.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class FlowViewModel(application: Application) : AndroidViewModel(application) {
    private val api = FlowApi(application.applicationContext)

    private val _session = MutableStateFlow<Session?>(null)
    val session: StateFlow<Session?> = _session.asStateFlow()

    private val _profile = MutableStateFlow<Profile?>(null)
    val profile: StateFlow<Profile?> = _profile.asStateFlow()

    private val _feed = MutableStateFlow<List<VideoItem>>(emptyList())
    val feed: StateFlow<List<VideoItem>> = _feed.asStateFlow()

    private val _followingOnly = MutableStateFlow(false)
    val followingOnly: StateFlow<Boolean> = _followingOnly.asStateFlow()

    private val _loadingFeed = MutableStateFlow(true)
    val loadingFeed: StateFlow<Boolean> = _loadingFeed.asStateFlow()

    private val _liked = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val liked: StateFlow<Map<String, Boolean>> = _liked.asStateFlow()

    private val _bookmarked = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val bookmarked: StateFlow<Map<String, Boolean>> = _bookmarked.asStateFlow()

    private val _followingUsers = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val followingUsers: StateFlow<Map<String, Boolean>> = _followingUsers.asStateFlow()

    private val _comments = MutableStateFlow<List<CommentItem>>(emptyList())
    val comments: StateFlow<List<CommentItem>> = _comments.asStateFlow()

    private val _notifications = MutableStateFlow<List<NotificationItem>>(emptyList())
    val notifications: StateFlow<List<NotificationItem>> = _notifications.asStateFlow()

    private val _searchProfiles = MutableStateFlow<List<Profile>>(emptyList())
    val searchProfiles: StateFlow<List<Profile>> = _searchProfiles.asStateFlow()

    private val _searchVideos = MutableStateFlow<List<VideoItem>>(emptyList())
    val searchVideos: StateFlow<List<VideoItem>> = _searchVideos.asStateFlow()

    private val _profileStats = MutableStateFlow(ProfileStats())
    val profileStats: StateFlow<ProfileStats> = _profileStats.asStateFlow()

    private val _profileVideos = MutableStateFlow<List<VideoItem>>(emptyList())
    val profileVideos: StateFlow<List<VideoItem>> = _profileVideos.asStateFlow()

    private val _uploading = MutableStateFlow(false)
    val uploading: StateFlow<Boolean> = _uploading.asStateFlow()

    private val _uploadProgress = MutableStateFlow(0f)
    val uploadProgress: StateFlow<Float> = _uploadProgress.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val priming = mutableSetOf<String>()
    private val viewed = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            runCatching {
                _session.value = api.currentSession()
                _session.value?.let { s ->
                    api.ensureProfile(s)
                    _profile.value = api.getMyProfile(s)
                    refreshProfileData()
                }
            }.onFailure { _message.value = it.message }
            refreshFeed()
        }
    }

    fun clearMessage() { _message.value = null }

    fun refreshFeed() {
        viewModelScope.launch {
            _loadingFeed.value = true
            runCatching { api.fetchFeed(_session.value, _followingOnly.value) }
                .onSuccess { _feed.value = it }
                .onFailure { _message.value = it.message ?: "Couldn't load feed" }
            _loadingFeed.value = false
        }
    }

    fun setFollowingOnly(value: Boolean) {
        if (_followingOnly.value == value) return
        _followingOnly.value = value
        refreshFeed()
    }

    fun signIn(email: String, password: String) {
        if (email.isBlank() || password.length < 6) { _message.value = "Enter a valid email and a password with at least 6 characters"; return }
        viewModelScope.launch {
            _busy.value = true
            runCatching { api.signIn(email, password) }
                .onSuccess { outcome ->
                    if (outcome.session != null) {
                        _session.value = outcome.session
                        _profile.value = api.getMyProfile(outcome.session)
                        _message.value = "Welcome back"
                        refreshProfileData()
                        refreshFeed()
                    } else _message.value = outcome.message ?: "Sign-in failed"
                }.onFailure { _message.value = it.message }
            _busy.value = false
        }
    }

    fun signUp(email: String, password: String) {
        if (email.isBlank() || password.length < 6) { _message.value = "Enter a valid email and a password with at least 6 characters"; return }
        viewModelScope.launch {
            _busy.value = true
            runCatching { api.signUp(email, password) }
                .onSuccess { outcome ->
                    when {
                        outcome.session != null -> {
                            _session.value = outcome.session
                            _profile.value = api.getMyProfile(outcome.session)
                            _message.value = "Account created"
                            refreshProfileData(); refreshFeed()
                        }
                        outcome.needsEmailVerification -> _message.value = outcome.message ?: "Check your email"
                        else -> _message.value = outcome.message ?: "Registration failed"
                    }
                }.onFailure { _message.value = it.message }
            _busy.value = false
        }
    }

    fun signOut() {
        viewModelScope.launch {
            api.signOut()
            _session.value = null
            _profile.value = null
            _profileStats.value = ProfileStats()
            _profileVideos.value = emptyList()
            _liked.value = emptyMap()
            _bookmarked.value = emptyMap()
            _notifications.value = emptyList()
            _followingUsers.value = emptyMap()
            _followingOnly.value = false
            refreshFeed()
        }
    }

    fun primeFollow(profileId: String) {
        val s = _session.value ?: return
        if (profileId == s.userId || _followingUsers.value.containsKey(profileId)) return
        viewModelScope.launch {
            runCatching { api.isFollowing(s, profileId) }
                .onSuccess { value -> _followingUsers.update { it + (profileId to value) } }
        }
    }

    fun toggleFollow(profileId: String) {
        val s = _session.value ?: run { _message.value = "Sign in to follow creators"; return }
        if (profileId == s.userId) return
        val current = _followingUsers.value[profileId] ?: false
        _followingUsers.update { it + (profileId to !current) }
        viewModelScope.launch {
            runCatching { api.toggleFollow(s, profileId, current) }
                .onFailure { _followingUsers.update { map -> map + (profileId to current) }; _message.value = it.message }
        }
    }

    fun primeActions(videoId: String) {
        val s = _session.value ?: return
        if (_liked.value.containsKey(videoId) && _bookmarked.value.containsKey(videoId)) return
        if (!priming.add(videoId)) return
        viewModelScope.launch {
            runCatching {
                val l = api.isLiked(s, videoId)
                val b = api.isBookmarked(s, videoId)
                _liked.update { it + (videoId to l) }
                _bookmarked.update { it + (videoId to b) }
            }
            priming.remove(videoId)
        }
    }

    fun registerView(videoId: String) {
        val s = _session.value ?: return
        if (!viewed.add(videoId)) return
        viewModelScope.launch { api.registerView(s, videoId) }
    }

    fun toggleLike(video: VideoItem) {
        val s = _session.value ?: run { _message.value = "Sign in to like videos"; return }
        val current = _liked.value[video.id] ?: false
        _liked.update { it + (video.id to !current) }
        _feed.update { list -> list.map { if (it.id == video.id) it.copy(likesCount = (it.likesCount + if (current) -1 else 1).coerceAtLeast(0)) else it } }
        viewModelScope.launch {
            runCatching { api.toggleLike(s, video.id, current) }
                .onFailure {
                    _liked.update { map -> map + (video.id to current) }
                    _feed.update { list -> list.map { if (it.id == video.id) it.copy(likesCount = (it.likesCount + if (current) 1 else -1).coerceAtLeast(0)) else it } }
                    _message.value = it.message
                }
        }
    }

    fun toggleBookmark(videoId: String) {
        val s = _session.value ?: run { _message.value = "Sign in to save videos"; return }
        val current = _bookmarked.value[videoId] ?: false
        _bookmarked.update { it + (videoId to !current) }
        viewModelScope.launch {
            runCatching { api.toggleBookmark(s, videoId, current) }
                .onFailure { _bookmarked.update { map -> map + (videoId to current) }; _message.value = it.message }
        }
    }

    fun loadComments(videoId: String) {
        viewModelScope.launch {
            runCatching { api.fetchComments(videoId, _session.value) }
                .onSuccess { _comments.value = it }
                .onFailure { _message.value = it.message }
        }
    }

    fun addComment(videoId: String, body: String) {
        val s = _session.value ?: run { _message.value = "Sign in to comment"; return }
        if (body.trim().isBlank()) return
        viewModelScope.launch {
            runCatching { api.addComment(s, videoId, body) }
                .onSuccess {
                    loadComments(videoId)
                    _feed.update { list -> list.map { if (it.id == videoId) it.copy(commentsCount = it.commentsCount + 1) else it } }
                }.onFailure { _message.value = it.message }
        }
    }

    fun search(query: String) {
        viewModelScope.launch {
            runCatching { api.search(query, _session.value) }
                .onSuccess { (profiles, videos) -> _searchProfiles.value = profiles; _searchVideos.value = videos }
                .onFailure { _message.value = it.message }
        }
    }

    fun loadNotifications() {
        val s = _session.value ?: return
        viewModelScope.launch {
            runCatching { api.fetchNotifications(s) }
                .onSuccess { _notifications.value = it; runCatching { api.markNotificationsRead(s) } }
                .onFailure { _message.value = it.message }
        }
    }

    fun refreshProfileData() {
        val s = _session.value ?: return
        viewModelScope.launch {
            runCatching {
                _profile.value = api.getMyProfile(s)
                _profileStats.value = api.getProfileStats(s.userId, s)
                _profileVideos.value = api.fetchProfileVideos(s.userId, s)
            }.onFailure { _message.value = it.message }
        }
    }

    fun updateProfile(username: String, displayName: String, bio: String, avatarUri: Uri?) {
        val s = _session.value ?: return
        val current = _profile.value ?: return
        viewModelScope.launch {
            _busy.value = true
            runCatching {
                val avatar = if (avatarUri != null) api.uploadAvatar(s, avatarUri) else current.avatarUrl
                api.updateProfile(s, username, displayName, bio, avatar)
            }.onSuccess {
                _profile.value = it
                _message.value = "Profile updated"
                refreshFeed()
            }.onFailure { _message.value = it.message }
            _busy.value = false
        }
    }

    fun uploadVideo(uri: Uri, caption: String, musicTitle: String, onDone: () -> Unit) {
        val s = _session.value ?: run { _message.value = "Sign in before uploading"; return }
        viewModelScope.launch {
            _uploading.value = true
            _uploadProgress.value = 0f
            runCatching { api.uploadVideo(s, uri, caption, musicTitle) { p -> _uploadProgress.value = p } }
                .onSuccess {
                    _message.value = "Video published"
                    refreshFeed(); refreshProfileData(); onDone()
                }.onFailure { _message.value = it.message ?: "Upload failed" }
            _uploading.value = false
        }
    }
}
