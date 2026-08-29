package app.flow.mobile.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.flow.mobile.FlowViewModel
import app.flow.mobile.data.CommentItem
import app.flow.mobile.data.NotificationItem
import app.flow.mobile.data.Profile
import app.flow.mobile.data.VideoItem
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

private val FlowBlack = Color(0xFF050506)
private val FlowPanel = Color(0xFF111114)
private val FlowPanel2 = Color(0xFF19191E)
private val FlowText = Color(0xFFF6F6F8)
private val FlowMuted = Color(0xFF9999A3)
private val FlowAccent = Color(0xFF35C8F0)
private val FlowHeart = Color(0xFFFF416C)

private enum class Tab { Feed, Discover, Create, Inbox, Profile }

@Composable
fun FlowApp(viewModel: FlowViewModel) {
    val message by viewModel.message.collectAsStateWithLifecycle()
    val session by viewModel.session.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf(Tab.Feed) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(message) {
        val text = message ?: return@LaunchedEffect
        snackbar.showSnackbar(text)
        viewModel.clearMessage()
    }
    LaunchedEffect(tab, session?.userId) {
        when (tab) {
            Tab.Inbox -> viewModel.loadNotifications()
            Tab.Profile -> viewModel.refreshProfileData()
            else -> Unit
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = FlowAccent,
            background = FlowBlack,
            surface = FlowPanel,
            onPrimary = Color.Black,
            onBackground = FlowText,
            onSurface = FlowText
        )
    ) {
        Box(Modifier.fillMaxSize().background(FlowBlack)) {
            when (tab) {
                Tab.Feed -> FeedScreen(viewModel)
                Tab.Discover -> DiscoverScreen(viewModel)
                Tab.Create -> CreateScreen(viewModel, onPublished = { tab = Tab.Feed })
                Tab.Inbox -> InboxScreen(viewModel, signedIn = session != null, onOpenProfile = { tab = Tab.Profile })
                Tab.Profile -> ProfileScreen(viewModel)
            }
            BottomBar(tab, onTab = { tab = it }, modifier = Modifier.align(Alignment.BottomCenter))
            SnackbarHost(snackbar, modifier = Modifier.align(Alignment.TopCenter).padding(top = 50.dp, start = 12.dp, end = 12.dp))
        }
    }
}

@Composable
private fun BottomBar(selected: Tab, onTab: (Tab) -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), color = Color.Black.copy(alpha = 0.94f), shadowElevation = 8.dp) {
        Row(
            Modifier.navigationBarsPadding().height(62.dp).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BottomItem(Tab.Feed, selected, Icons.Rounded.Home, "Home", onTab)
            BottomItem(Tab.Discover, selected, Icons.Rounded.Search, "Discover", onTab)
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(15.dp)).background(FlowText).clickable { onTab(Tab.Create) },
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Rounded.Add, "Create", tint = Color.Black, modifier = Modifier.size(28.dp)) }
            BottomItem(Tab.Inbox, selected, Icons.Rounded.Notifications, "Inbox", onTab)
            BottomItem(Tab.Profile, selected, Icons.Rounded.Person, "Profile", onTab)
        }
    }
}

@Composable
private fun BottomItem(tab: Tab, selected: Tab, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onTab: (Tab) -> Unit) {
    val active = tab == selected
    Column(
        Modifier.width(58.dp).clickable { onTab(tab) }.padding(vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, label, tint = if (active) Color.White else FlowMuted, modifier = Modifier.size(23.dp))
        Text(label, color = if (active) Color.White else FlowMuted, fontSize = 9.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
private fun FeedScreen(viewModel: FlowViewModel) {
    val feed by viewModel.feed.collectAsStateWithLifecycle()
    val loading by viewModel.loadingFeed.collectAsStateWithLifecycle()
    val followingOnly by viewModel.followingOnly.collectAsStateWithLifecycle()
    val liked by viewModel.liked.collectAsStateWithLifecycle()
    val bookmarked by viewModel.bookmarked.collectAsStateWithLifecycle()
    val followingUsers by viewModel.followingUsers.collectAsStateWithLifecycle()
    val session by viewModel.session.collectAsStateWithLifecycle()
    val comments by viewModel.comments.collectAsStateWithLifecycle()
    var commentsFor by remember { mutableStateOf<VideoItem?>(null) }
    val pager = rememberPagerState(pageCount = { feed.size })

    LaunchedEffect(pager.currentPage, feed) {
        val video = feed.getOrNull(pager.currentPage) ?: return@LaunchedEffect
        viewModel.primeActions(video.id)
        viewModel.primeFollow(video.userId)
        delay(800)
        if (pager.currentPage < feed.size && feed[pager.currentPage].id == video.id) viewModel.registerView(video.id)
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when {
            loading && feed.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Color.White) }
            feed.isEmpty() -> EmptyFeed(followingOnly, session != null, onRefresh = viewModel::refreshFeed)
            else -> VerticalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
                val video = feed[page]
                VideoPage(
                    video = video,
                    active = pager.currentPage == page,
                    liked = liked[video.id] == true,
                    bookmarked = bookmarked[video.id] == true,
                    following = followingUsers[video.userId] == true,
                    ownVideo = session?.userId == video.userId,
                    onLike = { viewModel.toggleLike(video) },
                    onComments = { commentsFor = video; viewModel.loadComments(video.id) },
                    onBookmark = { viewModel.toggleBookmark(video.id) },
                    onFollow = { viewModel.toggleFollow(video.userId) }
                )
            }
        }
        Row(
            Modifier.statusBarsPadding().align(Alignment.TopCenter).padding(top = 10.dp).clip(RoundedCornerShape(22.dp)).background(Color.Black.copy(alpha = .36f)).padding(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FeedToggle("Following", followingOnly) { viewModel.setFollowingOnly(true) }
            FeedToggle("For You", !followingOnly) { viewModel.setFollowingOnly(false) }
        }
    }

    commentsFor?.let { video ->
        CommentsSheet(video, comments, onDismiss = { commentsFor = null }, onSend = { viewModel.addComment(video.id, it) })
    }
}

@Composable
private fun FeedToggle(text: String, active: Boolean, onClick: () -> Unit) {
    Text(
        text,
        color = if (active) Color.White else Color.White.copy(alpha = .62f),
        fontSize = 14.sp,
        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
        modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(if (active) Color.White.copy(alpha = .13f) else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 15.dp, vertical = 8.dp)
    )
}

@Composable
private fun EmptyFeed(following: Boolean, signedIn: Boolean, onRefresh: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 34.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(if (following) Icons.Rounded.People else Icons.Rounded.Movie, null, tint = FlowMuted, modifier = Modifier.size(58.dp))
        Spacer(Modifier.height(18.dp))
        Text(if (following) "Your following feed is quiet" else "Flow is ready for its first video", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(if (following && !signedIn) "Sign in and follow creators to build this feed." else "Publish from the + tab, then swipe vertically here.", color = FlowMuted, fontSize = 14.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        FilledTonalButton(onClick = onRefresh) { Icon(Icons.Rounded.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Refresh") }
        Spacer(Modifier.height(70.dp))
    }
}

@Composable
private fun VideoPage(
    video: VideoItem,
    active: Boolean,
    liked: Boolean,
    bookmarked: Boolean,
    following: Boolean,
    ownVideo: Boolean,
    onLike: () -> Unit,
    onComments: () -> Unit,
    onBookmark: () -> Unit,
    onFollow: () -> Unit
) {
    val context = LocalContext.current
    Box(
        Modifier.fillMaxSize().background(Color.Black).pointerInput(video.id) {
            detectTapGestures(onDoubleTap = { onLike() })
        }
    ) {
        FlowVideoPlayer(video.videoUrl, active)
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .04f)))
        Column(
            Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 86.dp, bottom = 94.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("@${video.username}", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                if (video.verified) { Spacer(Modifier.width(5.dp)); Icon(Icons.Rounded.Verified, null, tint = FlowAccent, modifier = Modifier.size(16.dp)) }
            }
            if (video.caption.isNotBlank()) {
                Spacer(Modifier.height(7.dp))
                Text(video.caption, color = Color.White, fontSize = 14.sp, lineHeight = 19.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            if (video.musicTitle.isNotBlank()) {
                Spacer(Modifier.height(9.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.MusicNote, null, tint = Color.White, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp)); Text(video.musicTitle, color = Color.White, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
        Column(
            Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 86.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(contentAlignment = Alignment.BottomCenter) {
                Avatar(video.avatarUrl, video.displayName, 48.dp)
                if (!ownVideo) {
                    Box(
                        Modifier.offset(y = 9.dp).size(22.dp).clip(CircleShape).background(if (following) FlowPanel2 else FlowAccent).clickable(onClick = onFollow),
                        contentAlignment = Alignment.Center
                    ) { Icon(if (following) Icons.Rounded.Check else Icons.Rounded.Add, null, tint = if (following) Color.White else Color.Black, modifier = Modifier.size(15.dp)) }
                }
            }
            ActionButton(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, compact(video.likesCount), if (liked) FlowHeart else Color.White, onLike)
            ActionButton(Icons.Rounded.ChatBubble, compact(video.commentsCount), Color.White, onComments)
            ActionButton(if (bookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, "Save", if (bookmarked) FlowAccent else Color.White, onBookmark)
            ActionButton(Icons.Rounded.Share, "Share", Color.White) {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, video.videoUrl)
                }
                context.startActivity(Intent.createChooser(intent, "Share video"))
            }
        }
    }
}

@Composable
private fun FlowVideoPlayer(url: String, active: Boolean) {
    val context = LocalContext.current
    val player = remember(url) {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            setMediaItem(MediaItem.fromUri(url))
            prepare()
        }
    }
    LaunchedEffect(active) { player.playWhenReady = active; if (active) player.play() else player.pause() }
    DisposableEffect(player) { onDispose { player.release() } }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx -> PlayerView(ctx).apply { useController = false; resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM; this.player = player } },
        update = { it.player = player }
    )
}

@Composable
private fun ActionButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Column(Modifier.width(58.dp).clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(43.dp).clip(CircleShape).background(Color.Black.copy(alpha = .25f)), contentAlignment = Alignment.Center) {
            Icon(icon, label, tint = tint, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(3.dp)); Text(label, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CommentsSheet(video: VideoItem, comments: List<CommentItem>, onDismiss: () -> Unit, onSend: (String) -> Unit) {
    var text by remember(video.id) { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = FlowPanel, dragHandle = { BottomSheetDefaults.DragHandle(color = FlowMuted) }) {
        Column(Modifier.fillMaxWidth().heightIn(min = 360.dp, max = 620.dp).navigationBarsPadding()) {
            Text("${compact(video.commentsCount)} comments", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Spacer(Modifier.height(10.dp))
            if (comments.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Text("No comments yet", color = FlowMuted) }
            } else {
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(comments, key = { it.id }) { comment -> CommentRow(comment) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = text, onValueChange = { if (it.length <= 500) text = it }, modifier = Modifier.weight(1f),
                    placeholder = { Text("Add a comment") }, shape = RoundedCornerShape(22.dp), maxLines = 3,
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = FlowAccent, unfocusedBorderColor = FlowPanel2)
                )
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = { if (text.isNotBlank()) { onSend(text); text = "" } }, enabled = text.isNotBlank()) {
                    Icon(Icons.Rounded.Send, "Send", tint = if (text.isNotBlank()) FlowAccent else FlowMuted)
                }
            }
        }
    }
}

@Composable
private fun CommentRow(comment: CommentItem) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Avatar(comment.avatarUrl, comment.displayName, 38.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(comment.username, color = FlowMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                if (comment.verified) { Spacer(Modifier.width(4.dp)); Icon(Icons.Rounded.Verified, null, tint = FlowAccent, modifier = Modifier.size(13.dp)) }
            }
            Spacer(Modifier.height(3.dp)); Text(comment.body, color = Color.White, fontSize = 14.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
private fun DiscoverScreen(viewModel: FlowViewModel) {
    val profiles by viewModel.searchProfiles.collectAsStateWithLifecycle()
    val videos by viewModel.searchVideos.collectAsStateWithLifecycle()
    val following by viewModel.followingUsers.collectAsStateWithLifecycle()
    val session by viewModel.session.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }

    LaunchedEffect(query) {
        if (query.isBlank()) return@LaunchedEffect
        delay(350)
        viewModel.search(query)
    }
    LazyColumn(
        Modifier.fillMaxSize().background(FlowBlack).statusBarsPadding().padding(bottom = 72.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item { Text("Discover", fontSize = 30.sp, fontWeight = FontWeight.Black, color = Color.White) }
        item {
            OutlinedTextField(
                query, { query = it.take(80) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                leadingIcon = { Icon(Icons.Rounded.Search, null) }, placeholder = { Text("Search creators or captions") },
                shape = RoundedCornerShape(18.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = FlowAccent, unfocusedBorderColor = FlowPanel2)
            )
        }
        if (query.isBlank()) {
            item {
                Surface(shape = RoundedCornerShape(24.dp), color = FlowPanel, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp)) {
                        Icon(Icons.Rounded.Explore, null, tint = FlowAccent, modifier = Modifier.size(30.dp))
                        Spacer(Modifier.height(12.dp)); Text("Search the live network", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp)); Text("Creators and published captions are queried directly from the backend. No fake trending cards hiding under the rug.", color = FlowMuted, fontSize = 13.sp, lineHeight = 19.sp)
                    }
                }
            }
        } else {
            if (profiles.isNotEmpty()) {
                item { SectionTitle("Creators") }
                items(profiles, key = { it.id }) { profile ->
                    LaunchedEffect(profile.id) { viewModel.primeFollow(profile.id) }
                    CreatorRow(profile, following[profile.id] == true, own = session?.userId == profile.id, onFollow = { viewModel.toggleFollow(profile.id) })
                }
            }
            if (videos.isNotEmpty()) {
                item { SectionTitle("Videos") }
                items(videos, key = { it.id }) { video -> VideoSearchCard(video) }
            }
            if (profiles.isEmpty() && videos.isEmpty()) item { Text("No results yet", color = FlowMuted, modifier = Modifier.padding(top = 24.dp)) }
        }
    }
}

@Composable
private fun CreatorRow(profile: Profile, following: Boolean, own: Boolean, onFollow: () -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = FlowPanel) {
        Row(Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(profile.avatarUrl, profile.displayName, 48.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(profile.displayName, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1)
                    if (profile.verified) { Spacer(Modifier.width(4.dp)); Icon(Icons.Rounded.Verified, null, tint = FlowAccent, modifier = Modifier.size(16.dp)) }
                }
                Text("@${profile.username}", color = FlowMuted, fontSize = 12.sp)
                if (profile.bio.isNotBlank()) Text(profile.bio, color = FlowMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (!own) {
                Button(onClick = onFollow, shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = if (following) FlowPanel2 else FlowText, contentColor = if (following) Color.White else Color.Black)) {
                    Text(if (following) "Following" else "Follow", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun VideoSearchCard(video: VideoItem) {
    Surface(shape = RoundedCornerShape(18.dp), color = FlowPanel) {
        Row(Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 68.dp, height = 92.dp).clip(RoundedCornerShape(12.dp)).background(FlowPanel2), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(34.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("@${video.username}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp)); Text(video.caption.ifBlank { "Untitled video" }, color = FlowText, fontSize = 14.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp)); Text("${compact(video.likesCount)} likes  ·  ${compact(video.viewsCount)} views", color = FlowMuted, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun CreateScreen(viewModel: FlowViewModel, onPublished: () -> Unit) {
    val session by viewModel.session.collectAsStateWithLifecycle()
    val uploading by viewModel.uploading.collectAsStateWithLifecycle()
    val progress by viewModel.uploadProgress.collectAsStateWithLifecycle()
    var videoUri by remember { mutableStateOf<Uri?>(null) }
    var caption by remember { mutableStateOf("") }
    var music by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> videoUri = uri }

    Column(
        Modifier.fillMaxSize().background(FlowBlack).statusBarsPadding().padding(horizontal = 16.dp, vertical = 18.dp).padding(bottom = 72.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Create", fontSize = 30.sp, fontWeight = FontWeight.Black, color = Color.White)
        if (session == null) {
            Surface(shape = RoundedCornerShape(24.dp), color = FlowPanel, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Rounded.Lock, null, tint = FlowAccent, modifier = Modifier.size(42.dp))
                    Spacer(Modifier.height(14.dp)); Text("Sign in to publish", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp)); Text("Open Profile and create an account first. Public browsing stays available without login.", color = FlowMuted, textAlign = TextAlign.Center, fontSize = 13.sp)
                }
            }
            return
        }
        Surface(shape = RoundedCornerShape(24.dp), color = FlowPanel, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(18.dp)).background(FlowPanel2).clickable(enabled = !uploading) {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                    }, contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(if (videoUri == null) Icons.Rounded.VideoLibrary else Icons.Rounded.CheckCircle, null, tint = if (videoUri == null) FlowAccent else Color(0xFF56D685), modifier = Modifier.size(48.dp))
                        Spacer(Modifier.height(8.dp)); Text(if (videoUri == null) "Choose a video" else "Video selected", color = Color.White, fontWeight = FontWeight.Bold)
                        Text(if (videoUri == null) "MP4, MOV or WebM · up to 100 MB" else "Tap to choose another", color = FlowMuted, fontSize = 12.sp)
                    }
                }
                OutlinedTextField(caption, { caption = it.take(2200) }, modifier = Modifier.fillMaxWidth(), label = { Text("Caption") }, minLines = 3, maxLines = 6, shape = RoundedCornerShape(16.dp))
                OutlinedTextField(music, { music = it.take(120) }, modifier = Modifier.fillMaxWidth(), label = { Text("Sound / music title") }, singleLine = true, shape = RoundedCornerShape(16.dp), leadingIcon = { Icon(Icons.Rounded.MusicNote, null) })
                Button(
                    onClick = { videoUri?.let { viewModel.uploadVideo(it, caption, music) { videoUri = null; caption = ""; music = ""; onPublished() } } },
                    enabled = videoUri != null && !uploading,
                    modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = FlowText, contentColor = Color.Black)
                ) {
                    if (uploading) { CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.Black); Spacer(Modifier.width(10.dp)); Text("Uploading ${((progress * 100).toInt())}%") }
                    else { Icon(Icons.Rounded.Publish, null); Spacer(Modifier.width(8.dp)); Text("Publish", fontWeight = FontWeight.Bold) }
                }
                AnimatedVisibility(uploading) { LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = FlowAccent, trackColor = FlowPanel2) }
            }
        }
    }
}

@Composable
private fun InboxScreen(viewModel: FlowViewModel, signedIn: Boolean, onOpenProfile: () -> Unit) {
    val notifications by viewModel.notifications.collectAsStateWithLifecycle()
    LazyColumn(
        Modifier.fillMaxSize().background(FlowBlack).statusBarsPadding().padding(bottom = 72.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text("Inbox", fontSize = 30.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f)); IconButton(onClick = viewModel::loadNotifications, enabled = signedIn) { Icon(Icons.Rounded.Refresh, null) } } }
        if (!signedIn) {
            item {
                Surface(shape = RoundedCornerShape(24.dp), color = FlowPanel, modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenProfile)) {
                    Column(Modifier.padding(22.dp)) { Text("Your activity lives here", fontWeight = FontWeight.Bold, fontSize = 19.sp); Spacer(Modifier.height(6.dp)); Text("Sign in to receive likes, comments and follows.", color = FlowMuted, fontSize = 13.sp) }
                }
            }
        } else if (notifications.isEmpty()) {
            item { Text("No activity yet", color = FlowMuted, modifier = Modifier.padding(top = 30.dp)) }
        } else {
            items(notifications, key = { it.id }) { n -> NotificationRow(n) }
        }
    }
}

@Composable
private fun NotificationRow(n: NotificationItem) {
    val (icon, text) = when (n.type) {
        "like" -> Icons.Rounded.Favorite to "liked your video"
        "comment" -> Icons.Rounded.ChatBubble to "commented on your video"
        "follow" -> Icons.Rounded.PersonAdd to "started following you"
        else -> Icons.Rounded.Notifications to "sent an activity update"
    }
    Surface(shape = RoundedCornerShape(18.dp), color = if (n.readAt == null) FlowPanel2 else FlowPanel) {
        Row(Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(n.avatarUrl, n.displayName, 44.dp)
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text("@${n.username}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(text, color = FlowMuted, fontSize = 12.sp)
            }
            Icon(icon, null, tint = if (n.type == "like") FlowHeart else FlowAccent, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun ProfileScreen(viewModel: FlowViewModel) {
    val session by viewModel.session.collectAsStateWithLifecycle()
    val profile by viewModel.profile.collectAsStateWithLifecycle()
    val stats by viewModel.profileStats.collectAsStateWithLifecycle()
    val videos by viewModel.profileVideos.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()

    if (session == null) { AuthScreen(viewModel, busy); return }
    val p = profile ?: run {
        Box(Modifier.fillMaxSize().background(FlowBlack), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    var editing by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize().background(FlowBlack).statusBarsPadding().padding(bottom = 72.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Profile", fontSize = 30.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
                IconButton(onClick = viewModel::refreshProfileData) { Icon(Icons.Rounded.Refresh, null) }
                IconButton(onClick = viewModel::signOut) { Icon(Icons.Rounded.Logout, null) }
            }
        }
        item {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(p.avatarUrl, p.displayName, 92.dp)
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(p.displayName, color = Color.White, fontWeight = FontWeight.Black, fontSize = 22.sp)
                    if (p.verified) { Spacer(Modifier.width(5.dp)); Icon(Icons.Rounded.Verified, null, tint = FlowAccent, modifier = Modifier.size(20.dp)) }
                }
                Text("@${p.username}", color = FlowMuted, fontSize = 13.sp)
                if (p.bio.isNotBlank()) { Spacer(Modifier.height(8.dp)); Text(p.bio, color = FlowText, fontSize = 13.sp, textAlign = TextAlign.Center) }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Stat(compact(stats.following), "Following"); Stat(compact(stats.followers), "Followers"); Stat(compact(stats.likes), "Likes")
                }
                Spacer(Modifier.height(16.dp))
                OutlinedButton(onClick = { editing = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(15.dp)) { Icon(Icons.Rounded.Edit, null); Spacer(Modifier.width(8.dp)); Text("Edit profile") }
            }
        }
        item { SectionTitle("Videos · ${stats.videos}") }
        if (videos.isEmpty()) item { Text("No published videos yet", color = FlowMuted) }
        else item {
            LazyVerticalGrid(columns = GridCells.Fixed(3), modifier = Modifier.fillMaxWidth().heightIn(max = 900.dp), userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(videos, key = { it.id }) { v ->
                    Box(Modifier.aspectRatio(.72f).clip(RoundedCornerShape(10.dp)).background(FlowPanel2), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.PlayArrow, null, tint = Color.White.copy(alpha = .85f), modifier = Modifier.size(36.dp))
                        Text(compact(v.viewsCount), color = Color.White, fontSize = 10.sp, modifier = Modifier.align(Alignment.BottomStart).padding(7.dp))
                    }
                }
            }
        }
    }
    if (editing) EditProfileDialog(p, busy, onDismiss = { editing = false }, onSave = { u, d, b, a -> viewModel.updateProfile(u, d, b, a); editing = false })
}

@Composable
private fun AuthScreen(viewModel: FlowViewModel, busy: Boolean) {
    var signUp by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().background(FlowBlack).statusBarsPadding().padding(horizontal = 24.dp, vertical = 28.dp).padding(bottom = 72.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("FLOW", color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
        Text(if (signUp) "Create your creator account" else "Welcome back", color = FlowMuted, fontSize = 15.sp)
        Spacer(Modifier.height(28.dp))
        OutlinedTextField(email, { email = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Email") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), shape = RoundedCornerShape(16.dp), leadingIcon = { Icon(Icons.Rounded.Email, null) })
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(password, { password = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(16.dp), leadingIcon = { Icon(Icons.Rounded.Lock, null) })
        Spacer(Modifier.height(18.dp))
        Button(onClick = { if (signUp) viewModel.signUp(email, password) else viewModel.signIn(email, password) }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = FlowText, contentColor = Color.Black)) {
            if (busy) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.Black) else Text(if (signUp) "Create account" else "Sign in", fontWeight = FontWeight.Bold)
        }
        TextButton(onClick = { signUp = !signUp }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(if (signUp) "Already have an account? Sign in" else "New here? Create account", color = FlowAccent) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditProfileDialog(profile: Profile, busy: Boolean, onDismiss: () -> Unit, onSave: (String, String, String, Uri?) -> Unit) {
    var username by remember { mutableStateOf(profile.username) }
    var display by remember { mutableStateOf(profile.displayName) }
    var bio by remember { mutableStateOf(profile.bio) }
    var avatarUri by remember { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { avatarUri = it }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FlowPanel,
        title = { Text("Edit profile") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    Box(Modifier.clickable { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                        Avatar(avatarUri?.toString() ?: profile.avatarUrl, display, 76.dp)
                        Box(Modifier.align(Alignment.BottomEnd).size(26.dp).clip(CircleShape).background(FlowAccent), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.CameraAlt, null, tint = Color.Black, modifier = Modifier.size(15.dp)) }
                    }
                }
                OutlinedTextField(username, { username = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '.' || c == '_' }.take(24) }, label = { Text("Username") }, singleLine = true)
                OutlinedTextField(display, { display = it.take(40) }, label = { Text("Display name") }, singleLine = true)
                OutlinedTextField(bio, { bio = it.take(160) }, label = { Text("Bio") }, minLines = 3, maxLines = 4)
            }
        },
        confirmButton = { Button(onClick = { onSave(username, display, bio, avatarUri) }, enabled = !busy && username.length >= 3 && display.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun Avatar(url: String?, name: String, size: androidx.compose.ui.unit.Dp) {
    val label = name.trim().firstOrNull()?.uppercase() ?: "F"
    Box(Modifier.size(size).clip(CircleShape).background(FlowPanel2), contentAlignment = Alignment.Center) {
        if (!url.isNullOrBlank()) AsyncImage(model = url, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(label, color = Color.White, fontWeight = FontWeight.Black, fontSize = (size.value * .34f).sp)
    }
}

@Composable
private fun Stat(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(value, color = Color.White, fontWeight = FontWeight.Black, fontSize = 18.sp); Text(label, color = FlowMuted, fontSize = 11.sp) }
}

@Composable
private fun SectionTitle(text: String) { Text(text, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold) }

private fun compact(value: Long): String = when {
    value >= 1_000_000 -> String.format("%.1fM", value / 1_000_000.0).replace(".0M", "M")
    value >= 1_000 -> String.format("%.1fK", value / 1_000.0).replace(".0K", "K")
    else -> value.toString()
}
