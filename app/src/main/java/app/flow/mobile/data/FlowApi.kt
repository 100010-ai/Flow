package app.flow.mobile.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

private val Context.sessionDataStore by preferencesDataStore(name = "flow_session")

object FlowConfig {
    const val BASE_URL = "https://mdfknigbaqotfuaiphoj.supabase.co"
    const val API_KEY = "sb_publishable_zAnZJRuuImXHpVLPkYz-ZA_NeBBP2wK"
    const val VIDEO_BUCKET = "flow-videos"
    const val AVATAR_BUCKET = "flow-avatars"
}

class SessionStore(private val context: Context) {
    private val access = stringPreferencesKey("access")
    private val refresh = stringPreferencesKey("refresh")
    private val userId = stringPreferencesKey("user_id")
    private val email = stringPreferencesKey("email")
    private val expiresAt = longPreferencesKey("expires_at")

    suspend fun load(): Session? {
        val prefs = context.sessionDataStore.data.first()
        val a = prefs[access] ?: return null
        val r = prefs[refresh] ?: return null
        val u = prefs[userId] ?: return null
        return Session(a, r, u, prefs[email], prefs[expiresAt] ?: 0L)
    }

    suspend fun save(session: Session) {
        context.sessionDataStore.edit { prefs ->
            prefs[access] = session.accessToken
            prefs[refresh] = session.refreshToken
            prefs[userId] = session.userId
            session.email?.let { prefs[email] = it } ?: prefs.remove(email)
            prefs[expiresAt] = session.expiresAtEpochSeconds
        }
    }

    suspend fun clear() { context.sessionDataStore.edit { it.clear() } }
}

class FlowApi(private val context: Context) {
    private val store = SessionStore(context)
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .build()

    suspend fun currentSession(): Session? = withContext(Dispatchers.IO) {
        val existing = store.load() ?: return@withContext null
        if (existing.expiresAtEpochSeconds > (System.currentTimeMillis() / 1000L) + 60L) return@withContext existing
        refreshSession(existing.refreshToken) ?: run {
            store.clear()
            null
        }
    }

    suspend fun signUp(email: String, password: String): AuthOutcome = withContext(Dispatchers.IO) {
        val body = JSONObject().put("email", email.trim()).put("password", password).toString()
        val request = Request.Builder()
            .url("${FlowConfig.BASE_URL}/auth/v1/signup")
            .header("apikey", FlowConfig.API_KEY)
            .post(body.toRequestBody(jsonType))
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) return@withContext AuthOutcome(message = errorMessage(text, response.code))
            val json = JSONObject(text.ifBlank { "{}" })
            val access = json.optString("access_token")
            if (access.isBlank()) return@withContext AuthOutcome(needsEmailVerification = true, message = "Check your email to finish registration")
            val session = parseSession(json, email)
            store.save(session)
            ensureProfile(session)
            AuthOutcome(session = session)
        }
    }

    suspend fun signIn(email: String, password: String): AuthOutcome = withContext(Dispatchers.IO) {
        val body = JSONObject().put("email", email.trim()).put("password", password).toString()
        val request = Request.Builder()
            .url("${FlowConfig.BASE_URL}/auth/v1/token?grant_type=password")
            .header("apikey", FlowConfig.API_KEY)
            .post(body.toRequestBody(jsonType))
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) return@withContext AuthOutcome(message = errorMessage(text, response.code))
            val session = parseSession(JSONObject(text), email)
            store.save(session)
            ensureProfile(session)
            AuthOutcome(session = session)
        }
    }

    suspend fun signOut() = withContext(Dispatchers.IO) {
        val session = store.load()
        if (session != null) {
            runCatching {
                client.newCall(
                    Request.Builder()
                        .url("${FlowConfig.BASE_URL}/auth/v1/logout")
                        .header("apikey", FlowConfig.API_KEY)
                        .header("Authorization", "Bearer ${session.accessToken}")
                        .post(ByteArray(0).toRequestBody(null))
                        .build()
                ).execute().close()
            }
        }
        store.clear()
    }

    private fun parseSession(json: JSONObject, fallbackEmail: String?): Session {
        val user = json.optJSONObject("user") ?: JSONObject()
        val expiresIn = json.optLong("expires_in", 3600L)
        return Session(
            accessToken = json.getString("access_token"),
            refreshToken = json.getString("refresh_token"),
            userId = user.optString("id"),
            email = user.optString("email").ifBlank { fallbackEmail },
            expiresAtEpochSeconds = (System.currentTimeMillis() / 1000L) + expiresIn
        )
    }

    private suspend fun refreshSession(refreshToken: String): Session? = withContext(Dispatchers.IO) {
        val body = JSONObject().put("refresh_token", refreshToken).toString()
        val request = Request.Builder()
            .url("${FlowConfig.BASE_URL}/auth/v1/token?grant_type=refresh_token")
            .header("apikey", FlowConfig.API_KEY)
            .post(body.toRequestBody(jsonType))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@withContext null
            val json = JSONObject(response.body?.string().orEmpty())
            val session = parseSession(json, null)
            store.save(session)
            session
        }
    }

    suspend fun ensureProfile(session: Session) = withContext(Dispatchers.IO) {
        val existing = getArray("flow_profiles", mapOf("select" to "id", "id" to "eq.${session.userId}"), session)
        if (existing.length() > 0) return@withContext
        val suffix = session.userId.replace("-", "").take(10)
        val base = session.email?.substringBefore('@')?.lowercase()?.replace(Regex("[^a-z0-9._]"), "")?.take(12).orEmpty()
        val username = ((if (base.length >= 3) base else "flow") + suffix.take(6)).take(24)
        val displayName = session.email?.substringBefore('@')?.take(40)?.ifBlank { "Creator" } ?: "Creator"
        val payload = JSONArray().put(JSONObject()
            .put("id", session.userId)
            .put("username", username)
            .put("display_name", displayName)
            .put("bio", ""))
        post("flow_profiles", payload.toString(), session, prefer = "return=minimal")
    }

    suspend fun getMyProfile(session: Session): Profile? = withContext(Dispatchers.IO) {
        val arr = getArray("flow_profiles", mapOf("select" to "*", "id" to "eq.${session.userId}", "limit" to "1"), session)
        if (arr.length() == 0) null else parseProfile(arr.getJSONObject(0))
    }

    suspend fun updateProfile(session: Session, username: String, displayName: String, bio: String, avatarUrl: String?): Profile = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("username", username.trim().lowercase())
            .put("display_name", displayName.trim())
            .put("bio", bio.trim())
            .put("avatar_url", avatarUrl ?: JSONObject.NULL)
            .put("updated_at", java.time.Instant.now().toString())
        patch("flow_profiles", mapOf("id" to "eq.${session.userId}"), payload.toString(), session, "return=representation").let {
            val arr = JSONArray(it)
            parseProfile(arr.getJSONObject(0))
        }
    }

    suspend fun fetchFeed(session: Session?, followingOnly: Boolean): List<VideoItem> = withContext(Dispatchers.IO) {
        var params = linkedMapOf("select" to "*", "order" to "created_at.desc", "limit" to "40")
        if (followingOnly && session != null) {
            val follows = getArray("flow_follows", mapOf("select" to "following_id", "follower_id" to "eq.${session.userId}"), session)
            val ids = buildList { for (i in 0 until follows.length()) add(follows.getJSONObject(i).getString("following_id")) }
            if (ids.isEmpty()) return@withContext emptyList()
            params = LinkedHashMap(params)
            params["user_id"] = "in.(${ids.joinToString(",")})"
        }
        val arr = getArray("flow_video_feed", params, session)
        buildList { for (i in 0 until arr.length()) add(parseVideo(arr.getJSONObject(i))) }
    }

    suspend fun search(query: String, session: Session?): Pair<List<Profile>, List<VideoItem>> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isBlank()) return@withContext emptyList<Profile>() to emptyList()
        val profilesJson = getArray("flow_profiles", mapOf(
            "select" to "*",
            "or" to "(username.ilike.*$q*,display_name.ilike.*$q*)",
            "limit" to "20"
        ), session)
        val videoJson = getArray("flow_video_feed", mapOf(
            "select" to "*",
            "caption" to "ilike.*$q*",
            "order" to "created_at.desc",
            "limit" to "20"
        ), session)
        val profiles = buildList { for (i in 0 until profilesJson.length()) add(parseProfile(profilesJson.getJSONObject(i))) }
        val videos = buildList { for (i in 0 until videoJson.length()) add(parseVideo(videoJson.getJSONObject(i))) }
        profiles to videos
    }

    suspend fun isLiked(session: Session, videoId: String): Boolean = rowExists("flow_likes", mapOf("video_id" to "eq.$videoId", "user_id" to "eq.${session.userId}"), session)
    suspend fun isBookmarked(session: Session, videoId: String): Boolean = rowExists("flow_bookmarks", mapOf("video_id" to "eq.$videoId", "user_id" to "eq.${session.userId}"), session)

    suspend fun toggleLike(session: Session, videoId: String, currentlyLiked: Boolean) = withContext(Dispatchers.IO) {
        if (currentlyLiked) delete("flow_likes", mapOf("video_id" to "eq.$videoId", "user_id" to "eq.${session.userId}"), session)
        else post("flow_likes", JSONArray().put(JSONObject().put("video_id", videoId).put("user_id", session.userId)).toString(), session)
    }

    suspend fun toggleBookmark(session: Session, videoId: String, currentlyBookmarked: Boolean) = withContext(Dispatchers.IO) {
        if (currentlyBookmarked) delete("flow_bookmarks", mapOf("video_id" to "eq.$videoId", "user_id" to "eq.${session.userId}"), session)
        else post("flow_bookmarks", JSONArray().put(JSONObject().put("video_id", videoId).put("user_id", session.userId)).toString(), session)
    }

    suspend fun isFollowing(session: Session, profileId: String): Boolean = rowExists("flow_follows", mapOf("follower_id" to "eq.${session.userId}", "following_id" to "eq.$profileId"), session)

    suspend fun toggleFollow(session: Session, profileId: String, currentlyFollowing: Boolean) = withContext(Dispatchers.IO) {
        if (currentlyFollowing) delete("flow_follows", mapOf("follower_id" to "eq.${session.userId}", "following_id" to "eq.$profileId"), session)
        else post("flow_follows", JSONArray().put(JSONObject().put("follower_id", session.userId).put("following_id", profileId)).toString(), session)
    }

    suspend fun fetchComments(videoId: String, session: Session?): List<CommentItem> = withContext(Dispatchers.IO) {
        val arr = getArray("flow_comments", mapOf(
            "select" to "id,user_id,body,created_at,flow_profiles!flow_comments_user_id_fkey(username,display_name,avatar_url,verified)",
            "video_id" to "eq.$videoId",
            "order" to "created_at.desc",
            "limit" to "100"
        ), session)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val p = o.optJSONObject("flow_profiles") ?: JSONObject()
                add(CommentItem(
                    id = o.getString("id"), userId = o.getString("user_id"), body = o.optString("body"),
                    createdAt = o.optString("created_at"), username = p.optString("username", "user"),
                    displayName = p.optString("display_name", "Creator"), avatarUrl = p.optString("avatar_url").takeIf { it.isNotBlank() && it != "null" },
                    verified = p.optBoolean("verified", false)
                ))
            }
        }
    }

    suspend fun addComment(session: Session, videoId: String, body: String) = withContext(Dispatchers.IO) {
        post("flow_comments", JSONArray().put(JSONObject().put("video_id", videoId).put("user_id", session.userId).put("body", body.trim())).toString(), session)
    }

    suspend fun registerView(session: Session, videoId: String, progress: Double = 0.0) = withContext(Dispatchers.IO) {
        runCatching {
            post("flow_video_views", JSONArray().put(JSONObject().put("video_id", videoId).put("user_id", session.userId).put("progress", progress.coerceIn(0.0, 1.0))).toString(), session)
        }
    }

    suspend fun fetchNotifications(session: Session): List<NotificationItem> = withContext(Dispatchers.IO) {
        val arr = getArray("flow_notifications", mapOf(
            "select" to "id,type,created_at,read_at,actor_id,video_id,flow_profiles!flow_notifications_actor_id_fkey(username,display_name,avatar_url)",
            "order" to "created_at.desc",
            "limit" to "80"
        ), session)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val p = o.optJSONObject("flow_profiles") ?: JSONObject()
                add(NotificationItem(
                    id = o.getString("id"), type = o.optString("type"), createdAt = o.optString("created_at"),
                    readAt = o.optString("read_at").takeIf { it.isNotBlank() && it != "null" }, actorId = o.optString("actor_id").takeIf { it.isNotBlank() && it != "null" },
                    videoId = o.optString("video_id").takeIf { it.isNotBlank() && it != "null" }, username = p.optString("username", "user"),
                    displayName = p.optString("display_name", "Creator"), avatarUrl = p.optString("avatar_url").takeIf { it.isNotBlank() && it != "null" }
                ))
            }
        }
    }

    suspend fun markNotificationsRead(session: Session) = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("read_at", java.time.Instant.now().toString()).toString()
        patch("flow_notifications", mapOf("user_id" to "eq.${session.userId}", "read_at" to "is.null"), payload, session)
    }

    suspend fun getProfileStats(profileId: String, session: Session?): ProfileStats = withContext(Dispatchers.IO) {
        val followers = count("flow_follows", mapOf("following_id" to "eq.$profileId"), session)
        val following = count("flow_follows", mapOf("follower_id" to "eq.$profileId"), session)
        val videos = count("flow_videos", mapOf("user_id" to "eq.$profileId", "status" to "eq.ready"), session)
        val likesJson = getArray("flow_videos", mapOf("select" to "id", "user_id" to "eq.$profileId"), session)
        val videoIds = buildList { for (i in 0 until likesJson.length()) add(likesJson.getJSONObject(i).getString("id")) }
        val likes = if (videoIds.isEmpty()) 0 else count("flow_likes", mapOf("video_id" to "in.(${videoIds.joinToString(",")})"), session)
        ProfileStats(followers, following, likes, videos)
    }

    suspend fun fetchProfileVideos(profileId: String, session: Session?): List<VideoItem> = withContext(Dispatchers.IO) {
        val arr = getArray("flow_video_feed", mapOf("select" to "*", "user_id" to "eq.$profileId", "order" to "created_at.desc", "limit" to "60"), session)
        buildList { for (i in 0 until arr.length()) add(parseVideo(arr.getJSONObject(i))) }
    }

    suspend fun uploadVideo(session: Session, uri: Uri, caption: String, musicTitle: String, onProgress: (Float) -> Unit): VideoItem? = withContext(Dispatchers.IO) {
        val mime = context.contentResolver.getType(uri) ?: "video/mp4"
        val ext = when (mime) { "video/quicktime" -> "mov"; "video/webm" -> "webm"; else -> "mp4" }
        val path = "${session.userId}/${UUID.randomUUID()}.$ext"
        uploadObject(FlowConfig.VIDEO_BUCKET, path, uri, mime, session, onProgress)
        val publicUrl = "${FlowConfig.BASE_URL}/storage/v1/object/public/${FlowConfig.VIDEO_BUCKET}/$path"
        val payload = JSONArray().put(JSONObject()
            .put("user_id", session.userId)
            .put("video_path", path)
            .put("video_url", publicUrl)
            .put("caption", caption.trim())
            .put("music_title", musicTitle.trim())
            .put("visibility", "public")
            .put("status", "ready"))
        val result = post("flow_videos", payload.toString(), session, prefer = "return=representation")
        val inserted = JSONArray(result)
        if (inserted.length() == 0) return@withContext null
        fetchFeed(session, false).firstOrNull { it.id == inserted.getJSONObject(0).getString("id") }
    }

    suspend fun uploadAvatar(session: Session, uri: Uri): String = withContext(Dispatchers.IO) {
        val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
        val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
        val path = "${session.userId}/avatar-${System.currentTimeMillis()}.$ext"
        uploadObject(FlowConfig.AVATAR_BUCKET, path, uri, mime, session) { }
        "${FlowConfig.BASE_URL}/storage/v1/object/public/${FlowConfig.AVATAR_BUCKET}/$path"
    }

    private fun uploadObject(bucket: String, path: String, uri: Uri, mime: String, session: Session, progress: (Float) -> Unit) {
        val body = UriRequestBody(context.contentResolver, uri, mime, progress)
        val request = Request.Builder()
            .url("${FlowConfig.BASE_URL}/storage/v1/object/$bucket/$path")
            .header("apikey", FlowConfig.API_KEY)
            .header("Authorization", "Bearer ${session.accessToken}")
            .header("x-upsert", "false")
            .post(body)
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException(errorMessage(text, response.code))
        }
    }

    private suspend fun rowExists(table: String, filters: Map<String, String>, session: Session): Boolean = withContext(Dispatchers.IO) {
        val params = LinkedHashMap(filters); params["select"] = "*"; params["limit"] = "1"
        getArray(table, params, session).length() > 0
    }

    private fun buildUrl(path: String, params: Map<String, String> = emptyMap()): HttpUrl {
        val builder = "${FlowConfig.BASE_URL}/rest/v1/$path".toHttpUrl().newBuilder()
        params.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return builder.build()
    }

    private fun requestBuilder(url: HttpUrl, session: Session?): Request.Builder = Request.Builder()
        .url(url)
        .header("apikey", FlowConfig.API_KEY)
        .header("Authorization", "Bearer ${session?.accessToken ?: FlowConfig.API_KEY}")

    private fun getArray(table: String, params: Map<String, String>, session: Session?): JSONArray {
        val request = requestBuilder(buildUrl(table, params), session).get().build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException(errorMessage(text, response.code))
            return JSONArray(text.ifBlank { "[]" })
        }
    }

    private fun post(table: String, json: String, session: Session, prefer: String = "return=minimal"): String {
        val request = requestBuilder(buildUrl(table), session)
            .header("Content-Type", "application/json")
            .header("Prefer", prefer)
            .post(json.toRequestBody(jsonType)).build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException(errorMessage(text, response.code))
            return text.ifBlank { "[]" }
        }
    }

    private fun patch(table: String, filters: Map<String, String>, json: String, session: Session, prefer: String = "return=minimal"): String {
        val request = requestBuilder(buildUrl(table, filters), session)
            .header("Content-Type", "application/json")
            .header("Prefer", prefer)
            .patch(json.toRequestBody(jsonType)).build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException(errorMessage(text, response.code))
            return text.ifBlank { "[]" }
        }
    }

    private fun delete(table: String, filters: Map<String, String>, session: Session) {
        val request = requestBuilder(buildUrl(table, filters), session).delete().build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException(errorMessage(text, response.code))
        }
    }

    private fun count(table: String, filters: Map<String, String>, session: Session?): Long {
        val params = LinkedHashMap(filters); params["select"] = "*"
        val request = requestBuilder(buildUrl(table, params), session)
            .header("Prefer", "count=exact")
            .header("Range", "0-0")
            .get().build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException(errorMessage(text, response.code))
            val range = response.header("Content-Range").orEmpty()
            return range.substringAfter('/').toLongOrNull() ?: 0L
        }
    }

    private fun parseProfile(o: JSONObject) = Profile(
        id = o.getString("id"), username = o.optString("username"), displayName = o.optString("display_name", "Creator"),
        bio = o.optString("bio"), avatarUrl = o.optString("avatar_url").takeIf { it.isNotBlank() && it != "null" }, verified = o.optBoolean("verified", false)
    )

    private fun parseVideo(o: JSONObject) = VideoItem(
        id = o.getString("id"), userId = o.getString("user_id"), videoUrl = o.getString("video_url"), caption = o.optString("caption"),
        musicTitle = o.optString("music_title"), createdAt = o.optString("created_at"), username = o.optString("username", "user"),
        displayName = o.optString("display_name", "Creator"), avatarUrl = o.optString("avatar_url").takeIf { it.isNotBlank() && it != "null" },
        verified = o.optBoolean("verified", false), likesCount = o.optLong("likes_count", 0), commentsCount = o.optLong("comments_count", 0), viewsCount = o.optLong("views_count", 0)
    )

    private fun errorMessage(body: String, code: Int): String = runCatching {
        val o = JSONObject(body)
        o.optString("msg").ifBlank { o.optString("message") }.ifBlank { o.optString("error_description") }.ifBlank { "Request failed ($code)" }
    }.getOrElse { "Request failed ($code)" }
}

private class UriRequestBody(
    private val resolver: ContentResolver,
    private val uri: Uri,
    private val mime: String,
    private val onProgress: (Float) -> Unit
) : RequestBody() {
    override fun contentType() = mime.toMediaType()

    override fun contentLength(): Long {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getLong(0)
        }
        return -1L
    }

    override fun writeTo(sink: BufferedSink) {
        val total = contentLength().takeIf { it > 0 } ?: 0L
        resolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(64 * 1024)
            var sent = 0L
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                sink.write(buffer, 0, read)
                sent += read
                if (total > 0) onProgress((sent.toFloat() / total.toFloat()).coerceIn(0f, 1f))
            }
        } ?: throw IOException("Unable to read selected file")
    }
}
