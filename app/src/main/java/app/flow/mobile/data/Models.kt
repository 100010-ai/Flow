package app.flow.mobile.data

data class Session(val accessToken: String, val refreshToken: String, val userId: String, val email: String?, val expiresAtEpochSeconds: Long)
data class Profile(val id: String, val username: String, val displayName: String, val bio: String, val avatarUrl: String?, val verified: Boolean)
data class VideoItem(val id: String, val userId: String, val videoUrl: String, val caption: String, val musicTitle: String, val createdAt: String, val username: String, val displayName: String, val avatarUrl: String?, val verified: Boolean, val likesCount: Long, val commentsCount: Long, val viewsCount: Long)
data class CommentItem(val id: String, val userId: String, val body: String, val createdAt: String, val username: String, val displayName: String, val avatarUrl: String?, val verified: Boolean)
data class NotificationItem(val id: String, val type: String, val createdAt: String, val readAt: String?, val actorId: String?, val videoId: String?, val username: String, val displayName: String, val avatarUrl: String?)
data class ProfileStats(val followers: Long = 0, val following: Long = 0, val likes: Long = 0, val videos: Long = 0)
data class AuthOutcome(val session: Session? = null, val needsEmailVerification: Boolean = false, val message: String? = null)
