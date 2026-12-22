package app.sideline.tv.player

import app.sideline.tv.ui.fracIn

import app.sideline.tv.ui.SafeEffect

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import app.sideline.tv.ui.setSafeContent
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C as MC
import androidx.media3.common.Tracks
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import app.sideline.tv.ui.FocusCard
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import app.sideline.tv.SidelineApp
import app.sideline.tv.data.Channel
import app.sideline.tv.data.EpgItem
import app.sideline.tv.data.MovieInfo
import app.sideline.tv.data.ProgressEntry
import app.sideline.tv.data.MovieInfoService
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import app.sideline.tv.data.Net
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.focus.FocusRequester
import app.sideline.tv.ui.focusRequester
import app.sideline.tv.ui.Chip
import app.sideline.tv.ui.RatingBadge
import app.sideline.tv.ui.TvDialog
import app.sideline.tv.ui.C
import app.sideline.tv.ui.Pill
import app.sideline.tv.ui.SidelineTheme
import app.sideline.tv.ui.timeOf
import coil.compose.AsyncImage
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Live keys: ▲▼ change channel · ◀ previous channel · OK channel list · ⏪ watch from start (catch-up) · ≡ the film's page.
 * Movies/episodes: OK or Play pauses · ◀▶ skip 10s/30s · rewind/fast-forward keys work too.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
    private lateinit var player: ExoPlayer
    private val repo get() = SidelineApp.repo
    private val prefs get() = SidelineApp.prefs

    private var queue: List<Channel> = emptyList()
    private var current by mutableStateOf<Channel?>(null)
    private var previous: Channel? = null
    private var title by mutableStateOf("")
    private var subtitle by mutableStateOf("")
    private var showInfo by mutableStateOf(true)
    private var toast by mutableStateOf<String?>(null)
    private var epg by mutableStateOf<List<EpgItem>>(emptyList())
    private var live by mutableStateOf(true)
    private var catchUp by mutableStateOf(false)
    private var position by mutableLongStateOf(0L)
    private var duration by mutableLongStateOf(0L)
    private var vodKey: String? = null
    private var vodItem: Play.Item.Vod? = null
    private var vodUrl: String? = null
    private var playerView: PlayerView? = null
    private var paused by mutableStateOf(false)
    /** OK while watching live: channel list over the picture. */
    private var channelPanel by mutableStateOf(false)
    /** OK on live TV: the film's page (story, cast). */
    private var liveInfo by mutableStateOf(false)
    /** When live TV was paused (ms), or null if not paused. */
    private var pausedAt by mutableStateOf<Long?>(null)
    private var promptJob: Job? = null
    /** TV-guide reminder that just came due: OK = switch to that channel. */
    private var reminder by mutableStateOf<app.sideline.tv.data.Reminder?>(null)
    private var details by mutableStateOf<MovieInfo?>(null)
    private val tried = mutableSetOf<String>()
    private var infoJob: Job? = null
    private var toastJob: Job? = null
    private var stallJob: Job? = null
    /** Automatic reconnects of the current live channel (reset once it has played smoothly for 30 s). */
    private var retries = 0
    private var onBackup = false
    private var reconnectJob: Job? = null
    private var steadyJob: Job? = null
    private var epgJob: Job? = null

    // ---- pause & rewind live (saved for 30 minutes) ----
    private var ts: Timeshift? = null
    private var tsBaseTime = 0L
    private var behindMs by mutableLongStateOf(0L)
    // ---- skip intro/credits, next episode, remote guide ----
    private var segs: Segments.Info? = null
    private var skipLabel by mutableStateOf<String?>(null)
    private var nextLabel by mutableStateOf<String?>(null)
    private var nextIn by mutableStateOf(10)
    private var nextEp: Pair<app.sideline.tv.data.Episode, app.sideline.tv.data.Series>? = null
    private var nextCancelled = false
    private var keysCard by mutableStateOf<String?>(null)
    private var frameMatched = false

    companion object {
        /** The player that's open now (if any). */
        @Volatile var open: java.lang.ref.WeakReference<PlayerActivity>? = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        open = java.lang.ref.WeakReference(this)
        val item = Play.pending
        if (item == null) { finish(); return }

        // Subtitles: convert them while loading the file (Media3's default), and also let the text renderer
        // decode raw subtitle formats itself. Without the second part, some files/subtitle sources make the
        // player stop with ERROR_CODE_FAILED_RUNTIME_CHECK.
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildTextRenderers(
                context: android.content.Context, output: TextOutput, outputLooper: android.os.Looper,
                extensionRendererMode: Int, out: java.util.ArrayList<Renderer>,
            ) {
                out.add(TextRenderer(output, outputLooper).apply { experimentalSetLegacyDecodingEnabled(true) })
            }
        }
        // If the stick's first choice of video decoder won't start, try the next one instead of failing.
        renderers.setEnableDecoderFallback(true)
        // Big enough buffer to hold about 5 minutes of a paused live channel (the fallback for pausing when the
        // 30-minute saved copy isn't running): up to 160 MB, but never more than 30% of the memory Android lets
        // the app use, so a big buffer can't run the stick out of memory (that closes the app).
        val bufferBytes = minOf(160L * 1024 * 1024, (Runtime.getRuntime().maxMemory() * 0.30).toLong())
            .coerceAtLeast(32L * 1024 * 1024).toInt()
        val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 330_000, 2_500, 5_000)
            .setTargetBufferBytes(bufferBytes)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        player = ExoPlayer.Builder(this, renderers)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(
                // DefaultDataSource: streams go through OkHttp, but local files (downloaded subtitles) can be read too.
                // Using OkHttp alone made downloaded subtitles fail with ERROR_CODE_FAILED_RUNTIME_CHECK.
                DefaultMediaSourceFactory(DefaultDataSource.Factory(this, OkHttpDataSource.Factory(Net.http)))
                    .experimentalParseSubtitlesDuringExtraction(true),
            )
            .build()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                try {
                    // HLS fell too far behind the live point (e.g. after a long pause): jump back to live.
                    if (live && !catchUp && error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                        player.seekToDefaultPosition(); player.prepare(); player.playWhenReady = true
                        flash("Back to live")
                        return
                    }
                    val detail = (error.cause?.message ?: error.message ?: "").take(80)
                    handleFailure(error.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ') +
                        if (detail.isNotBlank()) ": $detail" else "")
                } catch (e: Exception) { app.sideline.tv.data.CrashLog.skipped(e, "player event: onPlayerError") }
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                try {
                    paused = !playWhenReady
                    updateAwake()
                    if (!live && player.playbackState == Player.STATE_READY) traktScrobble(if (playWhenReady) "start" else "pause")
                } catch (e: Exception) { app.sideline.tv.data.CrashLog.skipped(e, "player event: onPlayWhenReadyChanged") }
            }
            override fun onTracksChanged(tracks: Tracks) {
                try {
                    if (!live && !frameMatched) matchFrameRate(tracks)
                } catch (e: Exception) { app.sideline.tv.data.CrashLog.skipped(e, "player event: onTracksChanged") }
            }
            override fun onPlaybackStateChanged(state: Int) {
                try {
                    updateAwake()
                    stallJob?.cancel()
                    if (state == Player.STATE_BUFFERING && live && !catchUp) {
                        // A live stream stuck buffering this long is treated as dropped → reconnect.
                        stallJob = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) { delay(12_000); handleFailure("stalled") }
                    }
                    steadyJob?.cancel()
                    if (state == Player.STATE_READY && live) steadyJob = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) { delay(30_000); retries = 0 }
                    if (state == Player.STATE_READY && !live && !traktStarted && player.playWhenReady) traktScrobble("start")
                    if (state == Player.STATE_ENDED && !live) traktScrobble("stop")
                    if (state == Player.STATE_ENDED && live && !catchUp) handleFailure("ended")
                } catch (e: Exception) { app.sideline.tv.data.CrashLog.skipped(e, "player event: onPlaybackStateChanged") }
            }
        })

        when (item) {
            is Play.Item.Live -> { queue = item.queue; tune(item.channel) }
            is Play.Item.Vod -> {
                vodItem = item
                live = false
                vodKey = item.key
                title = item.title
                subtitle = item.subtitle
                start(item.url)
                val resume = if (item.fromStart) 0L else getSharedPreferences(app.sideline.tv.data.Profiles.store("resume"), MODE_PRIVATE).getLong(item.key, 0L)
                if (resume > 60_000) { player.seekTo(resume); flash("Resuming where you left off") }
                loadSegments(item)
                // Details for the pause screen.
                val mv = item.movie
                if (mv != null) lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) { details = MovieInfoService.get(mv) }
                else if (!item.plot.isNullOrBlank()) details = MovieInfo(title = item.subtitle, plot = item.plot, poster = item.image)
                showInfoBriefly()
            }
            is Play.Item.CatchUp -> { current = item.channel; catchUp = true; title = item.title; start(item.url) }
        }

        val ui = getSharedPreferences("player_ui", MODE_PRIVATE)
        val kind = if (item is Play.Item.Vod) "vod" else "live"
        if (!ui.getBoolean("keys_$kind", false)) {
            ui.edit().putBoolean("keys_$kind", true).apply()
            keysCard = kind
            lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) { delay(15_000); keysCard = null }
        }

        // A phone asking to connect: show its code here too.
        lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) {
            app.sideline.tv.data.PhoneRemote.pairCode.collect { code ->
                if (code != null) { toast = "📱 Phone remote code: $code"; toastJob?.cancel(); toastJob = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) { delay(60_000); toast = null } }
            }
        }
        lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) {
            SidelineApp.reminders.due.collect { r ->
                reminder = r
                promptJob?.cancel()
                promptJob = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) { delay(60_000); reminder = null }
            }
        }
        setSafeContent {
            SidelineTheme {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                useController = false
                                playerView = this
                                // Readable TV subtitles: white text on a soft dark box, a little larger than default.
                                subtitleView?.setStyle(
                                    CaptionStyleCompat(android.graphics.Color.WHITE, 0x99000000.toInt(), android.graphics.Color.TRANSPARENT,
                                        CaptionStyleCompat.EDGE_TYPE_NONE, android.graphics.Color.WHITE, null),
                                )
                                subtitleView?.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 1.15f)
                                keepScreenOn = true
                                player = this@PlayerActivity.player
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    PositionTicker()
                    InfoOverlay()
                    PauseOverlay()
                    ToastOverlay()
                    ReminderPrompt()
                    if (channelPanel) ChannelPanel()
                    if (liveInfo) current?.let { ch ->
                        LiveInfoPage(ch, epg, onClose = { liveInfo = false }, onChannels = { liveInfo = false; channelPanel = true },
                            onTune = { other -> liveInfo = false; tune(other) })
                    }
                    app.sideline.tv.ui.ChannelMenuHost()
                    app.sideline.tv.ui.ConfirmHost()
                    LiveExtras()
                }
            }
        }
    }

    // ---------- playback ----------

    private fun start(url: String, subtitle: java.io.File? = null, positionMs: Long = 0L) {
        stopTimeshift()
        val b = MediaItem.Builder().setUri(url)
        if (url.contains(".m3u8")) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        if (!live) vodUrl = url
        if (positionMs > 0) player.setMediaItem(b.build(), positionMs) else player.setMediaItem(b.build())
        player.prepare()
        player.playWhenReady = true
    }

    private fun tune(c: Channel, failover: Boolean = false) {
        val client = repo.client(c.accountId) ?: return
        if (!failover) {
            tried.clear()
            if (current != null && current?.key != c.key) previous = current
        }
        reconnectJob?.cancel()
        retries = 0
        onBackup = failover
        catchUp = false
        live = true
        current = c
        try { app.sideline.tv.data.CheesyWatch.onTune(c) } catch (_: Exception) {}
        title = c.name
        subtitle = repo.categoryName(c)
        tried += c.key
        if (!app.sideline.tv.data.isEventChannel(c.baseName)) prefs.pushRecent(c.key)
        startLive(client.liveUrl(c))
        showInfoBriefly()
        epgJob?.cancel()
        epg = emptyList()
        epgJob = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) { epg = repo.epg(c, 3) }
    }

    private fun handleFailure(why: String) {
        stallJob?.cancel()
        steadyJob?.cancel()
        val c = current
        if (live && !catchUp && c != null) {
            // 1) Reconnect the same channel, waiting a bit longer each time. The waits matter with a
            //    1-connection subscription: the provider needs a moment to let go of the dropped connection.
            val waits = if (onBackup) listOf(2, 4) else listOf(1, 2, 4, 6, 8)
            if (retries < waits.size) {
                val wait = waits[retries]
                retries++
                flash("Reconnecting… (try $retries of ${waits.size})")
                player.stop()
                reconnectJob?.cancel()
                reconnectJob = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) {
                    delay(wait * 1000L)
                    val client = repo.client(c.accountId) ?: return@launch
                    if (current?.key == c.key) startLive(client.liveUrl(c))
                }
                return
            }
            // 2) Another copy of the channel: same channel number first (e.g. the SD version), then same name.
            val backup = repo.backupsFor(c).firstOrNull { it.key !in tried }
            if (backup != null) {
                flash("Stream dropped. Switching to: ${backup.name}")
                player.stop()
                reconnectJob?.cancel()
                reconnectJob = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) { delay(1500); tune(backup, failover = true) }
                return
            }
            flash("This channel isn't working right now ($why). Press OK on it again or try another.")
        } else {
            flash("Couldn't play this ($why).")
        }
    }

    private fun zap(dir: Int) {
        val c = current ?: return
        if (queue.size < 2) return
        val i = queue.indexOfFirst { it.key == c.key }.coerceAtLeast(0)
        tune(queue[(i + dir + queue.size) % queue.size])
    }

    private fun watchFromStart() {
        val c = current ?: return
        if (!c.hasArchive) { flash("This channel doesn't offer catch-up"); return }
        val now = epg.firstOrNull { it.isNow }
        if (now == null) { flash("No guide info, so can't find the start"); return }
        val minutes = ((now.end - now.start) / 60).toInt().coerceAtLeast(30)
        val url = repo.client(c.accountId)?.timeshiftUrl(c, now.startRaw, minutes)
        if (url == null) { flash("Catch-up isn't available for this programme"); return }
        catchUp = true
        title = "From the start: ${now.title}"
        start(url)
        flash("Watching from the start. Press Back to return to live.")
    }


    // ---------- pause & rewind live ----------

    private fun startLive(url: String) {
        stopTimeshift()
        if (url.contains(".m3u8")) { start(url); return }
        ts = Timeshift(java.io.File(cacheDir, "timeshift/${System.nanoTime()}"), url)
        playTs(0L)
    }

    private fun playTs(offset: Long) {
        val t = ts ?: return
        tsBaseTime = t.timeAt(offset)
        val src = androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(t.factory)
            .createMediaSource(MediaItem.fromUri("timeshift://live?o=$offset&n=${System.nanoTime()}"))
        player.setMediaSource(src)
        player.prepare()
        player.playWhenReady = true
        pausedAt = null
    }

    private fun stopTimeshift() { ts?.stop(); ts = null; behindMs = 0L }

    private fun liveNowPos() = tsBaseTime + player.currentPosition

    private fun seekLive(delta: Long) {
        val t = ts ?: run { flash("Rewind isn't available on this channel"); return }
        val now = System.currentTimeMillis()
        val target = liveNowPos() + delta
        if (target >= now - 5_000) { playTs(t.offsetAt(now - 3_000)); flash("Back to live"); showInfoBriefly(); return }
        if (delta < 0 && target < t.oldestTime) flash("That's as far back as it goes right now")
        playTs(t.offsetAt(maxOf(target, t.oldestTime)))
        showInfoBriefly()
    }





    @Composable
    private fun LiveExtras() {
        if (nextLabel == null) skipLabel?.let { SkipPrompt(it) }
        nextLabel?.let { NextEpisodeCard(it, nextIn) }
        keysCard?.let { k ->
            if (k == "vod") KeysCard("Remote buttons · movies & shows", listOf(
                "OK  /  ⏯" to "Pause and play",
                "◀  ▶" to "Back 10 seconds · forward 30 seconds",
                "OK on a prompt" to "Skip the credits",
                "Back" to "Leave (your place is saved)",
            )) else KeysCard("Remote buttons · live TV", listOf(
                "OK" to "What's on: the story and the cast",
                "≡" to "Christmas & Romance channels on now",
                "▲  ▼" to "Change channel",
                "◀" to "Back to the last channel",
                "⏯" to "Pause (live TV is saved for 30 minutes)",
                "⏪  ⏩" to "Back / forward 30 seconds; ⏩ catches up to live",
                "Back" to "Leave",
            ))
        }
    }

    // ---------- movies & shows: frame rate, skip, next episode ----------

    /** Switches the TV to the film's frame rate (e.g. 24 fps), when the TV supports it. */
    private fun matchFrameRate(tracks: Tracks) {
        if (android.os.Build.VERSION.SDK_INT < 23) return
        val fmt = tracks.groups.firstOrNull { it.type == MC.TRACK_TYPE_VIDEO }?.getTrackFormat(0) ?: return
        val fps = fmt.frameRate
        if (fps <= 1f) return
        frameMatched = true
        @Suppress("DEPRECATION") val d = windowManager.defaultDisplay
        val cur = d.mode
        fun miss(r: Float): Float { val ratio = r / fps; val k = Math.round(ratio); return if (k < 1) 99f else kotlin.math.abs(ratio - k) / k + (k - 1) * 0.001f }
        val best = d.supportedModes.filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            .minByOrNull { miss(it.refreshRate) } ?: return
        if (best.modeId == cur.modeId || miss(best.refreshRate) > 0.002f || miss(cur.refreshRate) <= miss(best.refreshRate)) return
        window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
    }

    private fun loadSegments(v: Play.Item.Vod) {
        lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) {
            try {
                val e = v.episodeObj
                val sr = e?.let { ep -> repo.series.value.firstOrNull { it.accountId == ep.accountId && it.seriesId == v.seriesId } }
                val m = v.movie
                val tmdb = when {
                    m != null -> app.sideline.tv.data.Trakt.tmdbFor("movie:${m.key}", m.name, m.year, false)
                    e != null -> app.sideline.tv.data.Trakt.tmdbFor("series:${e.accountId}:${v.seriesId}", sr?.name ?: v.title, sr?.year, true)
                    else -> null
                } ?: return@launch
                segs = if (m != null) Segments.forMovie(tmdb) else e?.let { Segments.forEpisode(tmdb, it.season, it.number) }
            } catch (_: Exception) {}
        }
        val e = v.episodeObj ?: return
        lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) {
            try {
                val sr = repo.series.value.firstOrNull { it.accountId == e.accountId && it.seriesId == v.seriesId } ?: return@launch
                val eps = app.sideline.tv.data.Trakt.episodesOf(sr, 6 * 3600_000L)
                val i = eps.indexOfFirst { it.id == e.id }
                if (i >= 0) eps.getOrNull(i + 1)?.let { nextEp = it to sr }
            } catch (_: Exception) {}
        }
    }

    private fun checkSegments() {
        val pos = player.currentPosition; val dur = player.duration
        val s = segs
        skipLabel = when {
            s?.intro != null && pos >= s.intro.startMs && pos < s.intro.endMs - 1500 -> "Skip intro"
            s?.recap != null && pos >= s.recap.startMs && pos < s.recap.endMs - 1500 -> "Skip recap"
            s?.credits != null && nextEp == null && vodItem?.movie != null && dur > 0 && pos >= s.credits.startMs && pos < dur - 3000 -> "Skip credits"
            else -> null
        }
        // Next episode: when the credits start (if known), otherwise in the last 20 seconds.
        if (nextEp != null && !nextCancelled && nextLabel == null && dur > 60_000 && player.playWhenReady) {
            val at = s?.credits?.startMs?.takeIf { it in 1 until dur } ?: (dur - 20_000)
            if (pos in at until dur) startCountdown()
        }
    }

    private fun startCountdown() {
        val (e, _) = nextEp ?: return
        nextLabel = "S${e.season} E${e.number} · ${e.title}"
        lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) {
            for (sec in 10 downTo 1) { if (nextLabel == null) return@launch; nextIn = sec; delay(1000) }
            if (nextLabel != null) playNext()
        }
    }

    private fun playNext() {
        val (e, sr) = nextEp ?: return
        nextLabel = null
        saveResume()
        traktScrobble("stop")
        Play.episode(this, e, sr.name, sr.seriesId, sr.cover)
        finish()
    }

    private fun cancelNext() { nextLabel = null; nextCancelled = true; flash("Staying on this episode") }

    private fun doSkip() {
        val s = segs ?: return
        when (skipLabel) {
            "Skip intro" -> s.intro?.let { player.seekTo(it.endMs) }
            "Skip recap" -> s.recap?.let { player.seekTo(it.endMs) }
            "Skip credits" -> { saveResume(); traktScrobble("stop"); finish() }
        }
        skipLabel = null
    }

    // ---------- remote ----------

    // A key press that goes wrong is skipped and noted in the problem log instead of closing the app.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = try {
        handleKey(event)
    } catch (e: RuntimeException) {
        app.sideline.tv.data.CrashLog.skipped(e, "remote key (player)"); true
    }

    private fun handleKey(event: KeyEvent): Boolean {
        if (!::player.isInitialized) return super.dispatchKeyEvent(event)
        if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
        val liveMode = live && !catchUp
        if (keysCard != null) { keysCard = null; return true }
        if (nextLabel != null) when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { playNext(); return true }
            KeyEvent.KEYCODE_BACK -> { cancelNext(); return true }
        }
        if (!live && skipLabel != null && (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER)) {
            doSkip(); return true
        }
        reminder?.let { r ->
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    reminder = null
                    val c = repo.channel(r.channelKey)
                    if (c == null) flash("That channel isn't in your list any more") else {
                        if (!live) saveResume()
                        vodKey = null; details = null; vodItem = null
                        queue = listOf(c)
                        tune(c)
                    }
                    return true
                }
                KeyEvent.KEYCODE_BACK -> { reminder = null; return true }
            }
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                if (liveMode) zap(-1) else showInfoBriefly()
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> if (liveMode) { zap(1); return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (liveMode) {
                    val p = previous
                    if (p != null) tune(p) else flash("No previous channel yet")
                } else seekBy(-10_000)
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { if (liveMode) showInfoBriefly() else seekBy(30_000); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { if (liveMode) { if (ts != null) seekLive(-30_000) else watchFromStart() } else seekBy(-10_000); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (liveMode) seekLive(30_000) else seekBy(30_000); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (liveMode) liveInfo = true else togglePause()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> { togglePause(); return true }
            KeyEvent.KEYCODE_MENU -> { if (liveMode) channelPanel = true else showInfoBriefly(); return true }
            KeyEvent.KEYCODE_BACK -> {
                if (catchUp && current != null && Play.pending is Play.Item.Live) { tune(current!!); return true }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun togglePause() {
        val liveMode = live && !catchUp
        if (!liveMode) {
            player.playWhenReady = !player.playWhenReady
            showInfoBriefly()
            return
        }
        // ---- Live TV ----
        if (ts != null) {
            // Live TV is being saved: pause and carry on from the same moment (up to 30 minutes later).
            if (player.playWhenReady) {
                player.playWhenReady = false
                pausedAt = System.currentTimeMillis()
                showInfo = true
                flash("Paused. Live TV is being saved — carry on any time in the next 30 minutes.")
            } else {
                pausedAt = null
                player.playWhenReady = true
                showInfoBriefly()
            }
            return
        }
        if (player.playWhenReady) {
            player.playWhenReady = false
            pausedAt = System.currentTimeMillis()
            showInfo = true
            flash(if (current?.hasArchive == true) "Paused. Resume any time (this channel has catch-up)." else "Paused. Resume within about 5 minutes to carry on from here.")
            return
        }
        val c = current
        val since = pausedAt
        pausedAt = null
        val away = if (since == null) 0L else System.currentTimeMillis() - since
        when {
            // Catch-up channel paused for a while: continue from the exact moment via the provider's archive.
            c != null && since != null && c.hasArchive && away > 20_000 -> resumeFromArchive(c, since)
            away <= 5 * 60_000 -> { player.playWhenReady = true; showInfoBriefly() }
            c != null -> { tune(c); flash("Paused for over 5 minutes, so you're back to live.") }
        }
    }

    /** Plays a catch-up channel from [sinceMs] (when you paused), using the provider's archive. */
    private fun resumeFromArchive(c: Channel, sinceMs: Long) {
        val client = repo.client(c.accountId) ?: return
        // The archive wants the provider's local time; work out its offset from a guide entry.
        val sample = epg.firstOrNull { it.startRaw.length >= 16 && it.start > 0 }
        val offsetSec = sample?.let {
            try {
                val f = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                (f.parse(it.startRaw.substring(0, 16))!!.time / 1000) - it.start
            } catch (_: Exception) { null }
        } ?: (java.util.TimeZone.getDefault().getOffset(sinceMs) / 1000).toLong()
        val local = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            .format(java.util.Date(sinceMs + offsetSec * 1000))
        val url = client.timeshiftUrl(c, local, 240)
        if (url == null) { player.playWhenReady = true; return }
        catchUp = true
        val mins = ((System.currentTimeMillis() - sinceMs) / 60_000).coerceAtLeast(1)
        title = "${c.name} · $mins min behind live"
        start(url)
        flash("Carrying on from where you paused. Press Back to jump to live.")
    }

    private fun seekBy(ms: Long) {
        player.seekTo((player.currentPosition + ms).coerceAtLeast(0))
        showInfoBriefly()
    }

    private fun showInfoBriefly() {
        showInfo = true
        infoJob?.cancel()
        infoJob = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) { delay(5_000); if (player.playWhenReady && pausedAt == null) showInfo = false }
    }

    private fun flash(msg: String) {
        toast = msg
        toastJob?.cancel()
        toastJob = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) { delay(4_000); toast = null }
    }

    // ---------- keep the screensaver away while playing ----------

    private var wakeLock: android.os.PowerManager.WakeLock? = null

    /**
     * Screen stays on while something is playing or loading (including brief buffering, so the
     * screensaver can't sneak in mid-stream). Paused or stopped: the normal screensaver rules apply.
     */
    private fun updateAwake() {
        val state = player.playbackState
        val awake = player.playWhenReady && state != Player.STATE_IDLE && state != Player.STATE_ENDED
        if (awake) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (wakeLock?.isHeld != true) {
                val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
                @Suppress("DEPRECATION")
                wakeLock = pm.newWakeLock(
                    android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or android.os.PowerManager.ON_AFTER_RELEASE, "sideline:playback",
                ).apply { setReferenceCounted(false); acquire(6 * 3600_000L) }
            }
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            wakeLock?.let { if (it.isHeld) it.release() }
        }
    }

    override fun onPause() {
        super.onPause()
        wakeLock?.let { if (it.isHeld) it.release() }
        try { app.sideline.tv.data.CheesyWatch.onLeave() } catch (_: Exception) {}
        if (!::player.isInitialized) return
        saveResume()
        traktScrobble(if (traktFraction() >= 0.8f) "stop" else "pause")
        player.pause()
    }

    // ---------- Trakt (only for titles you chose to sync) ----------
    private var traktStarted = false
    private fun traktFraction(): Float {
        val d = player.duration
        return if (d > 0) (player.currentPosition.toFloat() / d).fracIn(0f, 1f) else 0f
    }
    private fun traktScrobble(action: String) {
        val v = vodItem ?: return
        if (live) return
        if (action == "start") traktStarted = true else if (!traktStarted) return
        app.sideline.tv.data.Trakt.scrobble(action, v, traktFraction())
    }

    private fun saveResume() {
        vodKey?.let { k ->
            val pos = player.currentPosition
            val dur = player.duration
            val nearEnd = dur > 0 && pos > dur - 5 * 60_000
            getSharedPreferences(app.sideline.tv.data.Profiles.store("resume"), MODE_PRIVATE).edit().putLong(k, if (nearEnd) 0L else pos).apply()
            // "Continue watching" list.
            val v = vodItem
            if (v != null && dur > 0) {
                val m = v.movie
                val e = v.episodeObj
                val now = System.currentTimeMillis()
                when {
                    m != null && nearEnd -> {
                        try { app.sideline.tv.data.CheesyWatch.onMovieFinished(m) } catch (_: Exception) {}
                        SidelineApp.progress.update(ProgressEntry(
                            key = k, kind = "movie", accountId = m.accountId, title = m.name, image = m.poster, position = pos,
                            duration = dur, updated = now, streamId = m.streamId, ext = m.ext,
                        ))
                    }
                    m != null -> SidelineApp.progress.update(ProgressEntry(
                        key = k, kind = "movie", accountId = m.accountId, title = details?.title?.takeIf { it.isNotBlank() } ?: m.name,
                        image = m.poster, position = pos, duration = dur, updated = now, streamId = m.streamId, ext = m.ext,
                    ))
                    e != null -> SidelineApp.progress.update(ProgressEntry(
                        key = k, kind = "episode", accountId = e.accountId, title = v.title, subtitle = v.subtitle,
                        image = v.seriesCover ?: e.image, position = pos, duration = dur, updated = now, ext = e.ext,
                        seriesId = v.seriesId, episodeId = e.id, season = e.season, episode = e.number, plot = e.plot,
                    ))
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::player.isInitialized) player.play()
        // Carry on counting live viewing after a pause (the Home button re-tunes in onStart instead).
        if (live && !catchUp) current?.let { try { app.sideline.tv.data.CheesyWatch.onTune(it) } catch (_: Exception) {} }
    }

    /** Left the app (Home button) while on live TV: let go of the provider connection; tune again on return. */
    private var releasedLive = false

    override fun onStop() {
        super.onStop()
        if (!::player.isInitialized || isFinishing) return
        if (live && !catchUp && current != null) {
            // Cancel the stall / reconnect timers too, or they'd restart the stream while the app is in the background.
            stallJob?.cancel(); reconnectJob?.cancel(); steadyJob?.cancel()
            stopTimeshift()
            player.stop()
            releasedLive = true
        }
    }

    override fun onStart() {
        super.onStart()
        if (releasedLive) {
            releasedLive = false
            pausedAt = null
            current?.let { tune(it) }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopTimeshift()
        if (open?.get() === this) open = null
        if (::player.isInitialized) player.release()
    }

    // ---------- overlays ----------

    @Composable
    private fun PositionTicker() {
        SafeEffect(Unit) {
            while (true) {
                position = player.currentPosition
                duration = player.duration.coerceAtLeast(0)
                behindMs = if (ts != null) (System.currentTimeMillis() - liveNowPos()).coerceAtLeast(0) else 0L
                if (!live) checkSegments()
                delay(500)
            }
        }
    }

    @Composable
    private fun InfoOverlay() {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            AnimatedVisibility(visible = showInfo && !(paused && !live), enter = fadeIn(), exit = fadeOut()) {
                Column(
                    Modifier.fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000), Color(0xF2000000))))
                        .padding(start = 56.dp, end = 56.dp, top = 80.dp, bottom = 36.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        current?.logo?.let { if (live) AsyncImage(model = it, contentDescription = null, modifier = Modifier.size(width = 96.dp, height = 54.dp)) }
                        if (live && current?.logo != null) Spacer(Modifier.width(18.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (live && !catchUp) {
                                    if (behindMs > 8_000) Pill("${fmt(behindMs)} BEHIND LIVE", C.Gold) else Pill("LIVE", C.Live, Color.White)
                                    Spacer(Modifier.width(10.dp))
                                }
                                if (catchUp) { Pill("CATCH-UP", C.Gold); Spacer(Modifier.width(10.dp)) }
                                Text(title, color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                            if (subtitle.isNotBlank()) Text(subtitle, color = C.Muted, fontSize = 15.sp)
                        }
                        Text(timeOf(System.currentTimeMillis()), color = C.Muted, fontSize = 18.sp)
                    }
                    Spacer(Modifier.height(14.dp))
                    if (live && !catchUp) {
                        val now = epg.firstOrNull { it.isNow }
                        val next = now?.let { epg.getOrNull(epg.indexOf(it) + 1) }
                        if (now != null) {
                            Text("${timeOf(now.start * 1000)} – ${timeOf(now.end * 1000)}   ${now.title}", color = C.Text, fontSize = 17.sp, maxLines = 1)
                            val frac = ((System.currentTimeMillis() / 1000 - now.start).toFloat() / (now.end - now.start).coerceAtLeast(1)).fracIn(0f, 1f)
                            ProgressBar(frac)
                        }
                        if (next != null) Text("Next  ${timeOf(next.start * 1000)}  ${next.title}", color = C.Muted, fontSize = 15.sp, maxLines = 1)
                        Text(
                            buildString {
                                if (pausedAt != null) append("⏸ PAUSED · ⏯ to carry on     ")
                                append("OK story & cast   ≡ channels   ▲▼ change channel   ◀ last channel   ⏯ pause")
                                if (ts != null) append("   ⏪ ⏩ 30 s" + if (behindMs > 8_000) " (⏩ to catch up)" else "")
                            },
                            color = C.Faint, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp),
                        )
                    } else {
                        if (duration > 0) {
                            ProgressBar(position.toFloat() / duration)
                            Text("${fmt(position)} / ${fmt(duration)}", color = C.Muted, fontSize = 15.sp)
                        }
                        Text(if (player.playWhenReady) "OK pause   ◀ −10s   ▶ +30s" + (skipLabel?.let { "   OK on \"$it\"" } ?: "")
                            else "Paused · OK to resume",
                            color = C.Faint, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
                    }
                }
            }
        }
    }




    @Composable
    private fun ReminderPrompt() {
        Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.TopEnd) {
            AnimatedVisibility(visible = reminder != null, enter = fadeIn(), exit = fadeOut()) {
                val r = reminder ?: return@AnimatedVisibility
                Column(
                    Modifier.width(420.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xF0131A22))
                        .border(2.dp, C.Accent, RoundedCornerShape(16.dp)).padding(18.dp),
                ) {
                    Text("🔔 Starting now", color = C.Accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(r.title, color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                    Text(r.channelName, color = C.Muted, fontSize = 14.sp)
                    Text("OK  switch to it     Back  dismiss", color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
                }
            }
        }
    }

    /**
     * OK while watching live (like TiviMate): groups on the left, channels with what's on now and a progress
     * bar on the right. OK switches channel; Menu (≡) on a channel = favourite / rename / move / hide.
     */
    @Composable
    private fun ChannelPanel() {
        val favs by prefs.favChannels.collectAsState()
        val favOrder by prefs.favOrder.collectAsState()
        val hiddenCats by prefs.hiddenCats.collectAsState()
        val cats by repo.liveCategories.collectAsState()
        val channels by repo.channels.collectAsState()
        val recentRaw by prefs.recentChannels.collectAsState()
        val recent = remember(recentRaw) { recentRaw.filter { k -> repo.channel(k)?.let { !app.sideline.tv.data.isEventChannel(it.baseName) } ?: false } }
        val cur = current
        val curCat = cur?.let { "${it.accountId}:${it.categoryId}" }
        val airV by app.sideline.tv.data.Cheesy.version.collectAsState()
        val xmasNow = remember(airV) { app.sideline.tv.data.Cheesy.nowChannels(app.sideline.tv.data.Cheesy.Kind.CHRISTMAS) }
        val romNow = remember(airV) { app.sideline.tv.data.Cheesy.nowChannels(app.sideline.tv.data.Cheesy.Kind.ROMANCE) }
        val romCh = app.sideline.tv.data.Cheesy.romanceChannels.collectAsState().value
        var group by remember { mutableStateOf(when { xmasNow.any { it.key == cur?.key } -> "__xmas"; romNow.any { it.key == cur?.key } -> "__rom"
            romCh.any { it.key == cur?.key } -> "__rch"; xmasNow.isNotEmpty() -> "__xmas"; else -> "__rch" }) }
        val groups = listOf("__xmas" to "🎄 Christmas on now", "__rom" to "❤ Romance on now", "__rch" to "❤ Romance channels",
            "__fav" to "★ Favourites", "__recent" to "⟲ Recent")
        val list = remember(group, airV, romCh, favs, favOrder, recent) {
            when (group) {
                "__xmas" -> xmasNow
                "__rom" -> romNow
                "__rch" -> romCh
                "__fav" -> prefs.orderedFavs().mapNotNull { repo.channel(it) }
                else -> recent.mapNotNull { repo.channel(it) }
            }
        }
        val listState = androidx.compose.foundation.lazy.rememberLazyListState()
        val curFocus = remember { FocusRequester() }
        SafeEffect(Unit) {
            val i = list.indexOfFirst { it.key == cur?.key }
            if (i > 0) listState.scrollToItem((i - 2).coerceAtLeast(0))
            delay(200)
            try { curFocus.requestFocus() } catch (_: Exception) {}
        }
        TvDialog({ channelPanel = false }, dim = false) {
            androidx.compose.runtime.CompositionLocalProvider(app.sideline.tv.ui.LocalPanelAlpha provides panelAlpha()) {
            Row(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxHeight().width(820.dp).background(panelColor()).padding(start = 28.dp, top = 24.dp, end = 16.dp)) {
                    LazyColumn(Modifier.width(220.dp), verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 40.dp)) {
                        if (cur?.hasArchive == true) item(key = "act-start") {
                            app.sideline.tv.ui.CategoryItem("⏮ Watch from start", false, selectOnFocus = false) { channelPanel = false; watchFromStart() }
                        }
                        items((groups).distinctBy { it.first }, key = { it.first }) { (k, name) ->
                            app.sideline.tv.ui.CategoryItem(name, group == k) { group = k }
                        }
                    }
                    Spacer(Modifier.width(16.dp))
                    LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 40.dp)) {
                        items((list).distinctBy { it.key }, key = { it.key }) { c ->
                            PanelChannelRow(c, c.key == cur?.key, c.key in favs,
                                modifier = if (c.key == cur?.key) Modifier.focusRequester(curFocus) else Modifier,
                                onClick = {
                                    channelPanel = false
                                    queue = list
                                    if (c.key != cur?.key) tune(c)
                                },
                                onMenu = { app.sideline.tv.ui.ChannelMenu.open(c, inFavourites = group == "__fav") })
                        }
                    }
                }
            }
            }
        }
    }

    /** Panel background with your chosen see-through level (Settings → Player panels). */
    @Composable
    private fun panelColor(): Color = C.Bg.copy(alpha = panelAlpha())

    @Composable
    private fun panelAlpha(): Float {
        val t by prefs.panelTransparency.collectAsState()
        return (100 - t) / 100f
    }

    @Composable
    private fun PanelChannelRow(c: Channel, playing: Boolean, fav: Boolean, modifier: Modifier, onClick: () -> Unit, onMenu: () -> Unit) {
        var now by remember(c.key) { mutableStateOf<EpgItem?>(null) }
        SafeEffect(c.key) {
            delay(150) // let fast scrolling skip rows
            val t = System.currentTimeMillis() / 1000
            now = repo.epgCached(c).firstOrNull { t in it.start until it.end }
        }
        FocusCard(onClick = onClick, onMenu = onMenu, modifier = modifier.fillMaxWidth().height(62.dp), scaleOnFocus = 1.02f,
            shape = RoundedCornerShape(10.dp)) { _ ->
            Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(model = c.logo, contentDescription = null, modifier = Modifier.size(width = 56.dp, height = 32.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (playing) { Text("▶ ", color = C.Accent, fontSize = 13.sp) }
                        Text(c.name, color = if (playing) C.Accent else C.Text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (fav) Text("  ★", color = C.Gold, fontSize = 13.sp)
                    }
                    val p = now
                    if (p != null) {
                        Text(p.title, color = C.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val frac = ((System.currentTimeMillis() / 1000 - p.start).toFloat() / (p.end - p.start).coerceAtLeast(1)).fracIn(0f, 1f)
                        Box(Modifier.padding(top = 3.dp).fillMaxWidth().height(2.dp).background(C.Surface2)) {
                            Box(Modifier.fillMaxWidth(frac).height(2.dp).background(C.Accent))
                        }
                    }
                }
            }
        }
    }




    /** Movies & episodes: pausing shows what you're watching — description, cast, where you are. */
    @Composable
    private fun PauseOverlay() {
        AnimatedVisibility(visible = paused && !live, enter = fadeIn(), exit = fadeOut()) {
            val d = details
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xF22A2C47), Color(0xD92A2C47), Color(0x802A2C47))))) {
                Row(Modifier.fillMaxSize().padding(start = 64.dp, end = 64.dp, top = 56.dp, bottom = 40.dp)) {
                    if (d?.poster != null) {
                        AsyncImage(model = d.poster, contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.size(width = 200.dp, height = 300.dp).clip(RoundedCornerShape(12.dp)))
                        Spacer(Modifier.width(36.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text("PAUSED", color = C.Accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(if (subtitle.isNotBlank() && d?.title == subtitle) title else (d?.title ?: title),
                            color = C.Text, fontSize = 32.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                        if (subtitle.isNotBlank()) Text(subtitle, color = C.Muted, fontSize = 18.sp)
                        if (d != null && (d.metaLine.isNotBlank() || d.certification.isNotBlank())) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                                if (d.certification.isNotBlank()) { RatingBadge(d.certification); Spacer(Modifier.width(10.dp)) }
                                Text(d.metaLine, color = C.Accent, fontSize = 15.sp)
                            }
                        }
                        Text(
                            when {
                                d == null -> "Looking up details…"
                                d.plot.isBlank() -> "No description found for this title."
                                else -> d.plot
                            },
                            color = C.Text, fontSize = 17.sp, maxLines = 8, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 16.dp),
                        )
                        if (d != null && d.director.isNotBlank()) Text("Director: ${d.director}", color = C.Muted, fontSize = 14.sp, maxLines = 1, modifier = Modifier.padding(top = 12.dp))
                        if (d != null && d.cast.isNotBlank()) Text("Cast: ${d.cast}", color = C.Muted, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (d != null && d.plotSource.isNotBlank()) Text(d.plotSource, color = C.Faint, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                        Spacer(Modifier.weight(1f))
                        if (duration > 0) {
                            ProgressBar(position.toFloat() / duration)
                            Text("${fmt(position)} / ${fmt(duration)}   ·   ${fmt((duration - position).coerceAtLeast(0))} left", color = C.Muted, fontSize = 15.sp)
                        }
                        Text("OK or Play to resume   ◀ −10s   ▶ +30s   Back to exit", color = C.Faint, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }
        }
    }

    @Composable
    private fun ProgressBar(frac: Float) {
        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(C.Surface2)) {
            Box(Modifier.fillMaxWidth(frac.fracIn(0f, 1f)).height(4.dp).background(C.Accent))
        }
    }

    @Composable
    private fun ToastOverlay() {
        val msg = toast
        Box(Modifier.fillMaxSize().padding(top = 36.dp), contentAlignment = Alignment.TopCenter) {
            AnimatedVisibility(visible = msg != null, enter = fadeIn(), exit = fadeOut()) {
                val shown = remember(msg) { msg ?: "" }
                Text(shown, color = C.Text, fontSize = 16.sp,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xE6131A22)).padding(horizontal = 20.dp, vertical = 12.dp))
            }
        }
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
}
