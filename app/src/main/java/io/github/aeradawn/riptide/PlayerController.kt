package io.github.aeradawn.riptide

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Player state and actions shared by the player UI. */
@UnstableApi
/** [ass]: libass for styled ASS subtitles, when on (built with the player, see [AssSupport]). */
class PlayerController(private val activity: ComponentActivity, val player: ExoPlayer, val ass: AssSupport? = null) {

    data class TrackOption(val group: Tracks.Group, val index: Int, val label: String, val selected: Boolean)

    var video by mutableStateOf<VideoEntity?>(null)
        private set
    var media by mutableStateOf<MediaEntity?>(null)
        private set
    var title by mutableStateOf("")
        private set
    var subtitle by mutableStateOf<String?>(null)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    /** Play pressed (true) or paused (false); unlike [isPlaying], stays true while buffering. */
    var playWhenReady by mutableStateOf(false)
        private set
    var playbackState by mutableIntStateOf(Player.STATE_IDLE)
        private set
    var error by mutableStateOf<String?>(null)
    var resizeMode by mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT)
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    var locked by mutableStateOf(false)
    var next by mutableStateOf<VideoEntity?>(null)
        private set
    var resumedFrom by mutableStateOf<Long?>(null)
    var tracksVersion by mutableIntStateOf(0)
        private set
    var stats by mutableStateOf<TorrentStream.Stats?>(null)
    /** The stats light (colour and blink) for the open video. */
    var light by mutableStateOf(StreamLight.State.GATHERING)
    private var lightTracker = StreamLight()
        private set
    var pieces by mutableStateOf(BooleanArray(0))
        private set

    private var stream: TorrentStream? = null
    private val scope = activity.lifecycleScope
    /** Survives the activity so the last progress save isn't cancelled on exit. */
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audio = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var volumeLevel = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
        audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)

    // For the file-details readout: the decoders ExoPlayer picked and frames it dropped.
    private var videoDecoder: String? = null
    private var audioDecoder: String? = null
    private var droppedFrames = 0
    private var timeoutRetries = 0
    /** P49: audio underruns since the last smoothness line. */
    @Volatile private var underruns = 0

    init {
        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onVideoDecoderInitialized(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) { videoDecoder = decoderName }
            override fun onAudioDecoderInitialized(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) { audioDecoder = decoderName }
            override fun onDroppedVideoFrames(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) { this@PlayerController.droppedFrames += droppedFrames }
            override fun onAudioUnderrun(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) { underruns++ }
        })
        if (TorrentEngine.verbose) player.addAnalyticsListener(VerbosePlayerLog)
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (playing) fetchSkippedFonts()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                this@PlayerController.playWhenReady = playWhenReady
            }

            override fun onPlaybackStateChanged(state: Int) {
                playbackState = state
                if (state == Player.STATE_ENDED) saveProgress()
            }

            override fun onPlayerError(e: PlaybackException) {
                // Leaving the app can time out the surface detach (slow decoder or look pipeline). The video
                // itself is fine: prepare again where it was instead of showing an error. Capped to avoid a loop.
                if (e.errorCode == PlaybackException.ERROR_CODE_TIMEOUT && timeoutRetries < 3) {
                    timeoutRetries++
                    TorrentEngine.note("PLAYER", "Player timed out (${e.cause?.message}); preparing again")
                    player.prepare()
                    return
                }
                // P36: the torrent left the session under the player (part file recovery removes and
                // re-adds it): open the same video again on the new one instead of an error (owner 12-10 01:00).
                // Once per 30 s per video, so a torrent that keeps failing still shows the error.
                val lostHandle = generateSequence(e as Throwable) { it.cause }.any { "invalid torrent handle" in (it.message ?: "") }
                val hash = openedHash
                if (lostHandle && hash.isNotEmpty() && System.currentTimeMillis() - handleReopenAt > 30_000) {
                    handleReopenAt = System.currentTimeMillis()
                    TorrentEngine.note("PLAYER", "Torrent ${hash.take(8)} was re-added under the player: opening the video again")
                    reopenSame(hash, openedIndex)
                    return
                }
                val causes = generateSequence(e as Throwable) { it.cause }.mapNotNull { it.message }.distinct().take(2)
                error = "Can't play this video (${e.errorCodeName}).\n${causes.joinToString("\n")}"
            }

            override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) {
                shownCue = cueGroup.cues.mapNotNull { it.text?.toString() }.joinToString("\n").ifBlank { null }
                if (firstCueLogged || cueGroup.cues.isEmpty()) return
                firstCueLogged = true
                val t = player.currentPosition / 1000
                TorrentEngine.note("PLAYER", "First subtitle line shown at ${t / 60}:${"%02d".format(t % 60)}")
            }

            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                // libass dropped its fonts with the old media: add the torrent's again (S4).
                fontsAdded = false
            }

            override fun onTracksChanged(tracks: Tracks) {
                tracksVersion++
                addFontsIfNeeded()
                checkSubtitles(tracks)
                restoreSubtitlePick(tracks)
                autoFindSubtitles(tracks)
            }
        })
    }

    fun open(s: TorrentStream, hash: String, index: Int, forCast: Boolean = false) {
        stream = s
        resetSlowSwarm()
        TestHooks.player = probe
        subtitlesChecked = false
        autoChecked = false
        onlineHits = null
        subtitleStatus = null
        error = null
        timeoutRetries = 0
        stats = null
        lightTracker = StreamLight()
        light = StreamLight.State.GATHERING
        pieces = BooleanArray(0)
        title = s.fileName
        subtitle = null
        openedHash = hash
        openedIndex = index
        externalSubs = ExternalSubtitles.saved(activity, hash, index)
        firstCueLogged = false
        prefetchedNext = false
        creditsStartMs = null
        creditsUnknown = false
        creditsReached = false
        creditsLooked = false
        creditsLookedFor = 0
        seenBeforeCredits = false
        // The last video's: a credits check or progress save before the new one loads would
        // otherwise act on it with the new video's position, or the reverse (P7).
        video = null
        next = null
        introMs = null
        introSkipped = false
        knownDurationMs = 0
        torrentFonts = emptyList()
        fontsAdded = false
        fontsLooked = false
        cancelCastUpNext()
        applyPreferences()
        scope.launch {
            // Look up where you left off first, and start the player there. (Starting at 0 and
            // jumping later downloaded and decoded the opening for nothing, and needed a seek.)
            val v = withContext(Dispatchers.IO) { Library.dao.video(hash, index) }
            val m = v?.let { withContext(Dispatchers.IO) { Library.dao.mediaNow(it.mediaId) } }
            val resume = v?.takeIf { it.positionMs > 10_000 && !it.watched && Settings.current.resumeMode != "NEVER" }?.positionMs
            if (stream !== s) return@launch // another video was opened meanwhile
            applyLanguages(m)
            prepareLook(showPrefs.look ?: Settings.current.defaultLook, showPrefs.effect ?: Settings.current.defaultEffect)
            // Starting part-way in (or for the TV) needs the MKV's seek index straight away.
            if (forCast || (resume ?: 0L) > 0L) withContext(Dispatchers.IO) { s.revealIndex() }
            player.setMediaSource(ExternalSubtitles.mediaSource(s, Uri.parse("torrent://stream/" + Uri.encode(s.fileName)), externalSubs, ass), if (forCast) 0L else resume ?: 0L)
            loadedStream = s
            player.prepare()
            // For the TV: load (to learn the tracks and length) but don't play here.
            player.playWhenReady = !forCast
            resumedFrom = resume
            video = v
            media = m
            title = m?.title ?: s.fileName
            subtitle = v?.takeIf { it.episode != null }?.let { listOfNotNull(EpisodeGuide.label(it, m), it.episodeTitle).joinToString("  ·  ") }
            next = v?.let { Library.nextAfter(it) }
        }
    }

    private var preferencesApplied = false
    private var prefetchedNext = false

    /** When the end credits start (TheIntroDB), once known. */
    var creditsStartMs by mutableStateOf<Long?>(null)
        private set
    /** Playback has reached the end credits. */
    var creditsReached by mutableStateOf(false)
        private set
    /** P56: the credits lookup finished with nothing usable for this video (shows "couldn't find the credits"). */
    var creditsUnknown by mutableStateOf(false)
        private set
    private var creditsLooked = false

    /** Last length the phone's player knew (it forgets once stopped for casting). */
    private var knownDurationMs = 0L

    /** Where playback is: the TV's position while casting, otherwise the phone's. */
    private fun positionNow(): Long =
        if (castSuspended) io.github.aeradawn.riptide.cast.CastManager.positionMs.value else player.currentPosition

    /** The video's length, from the phone's player, the TV, or what was last known. */
    private fun durationNow(): Long {
        player.duration.takeIf { it > 0 && it != C.TIME_UNSET && !castSuspended }?.let { knownDurationMs = it; return it }
        if (castSuspended) io.github.aeradawn.riptide.cast.CastManager.durationMs.value.takeIf { it > 0 }?.let { return it }
        return knownDurationMs
    }

    private fun lookUpCredits() {
        val dur = durationNow().takeIf { it > 0 } ?: return
        // The length first used can be off (an early estimate, or the TV's): look again with the
        // right one, or a credits time meant for another cut could stand (P6). Cached, so cheap.
        // P56: any change over a second, not 2 %: Arcane S01E04 was looked up with an early 38:50
        // (the episode is ~40 min), TheIntroDB's 38:55 was thrown out as past the end, and the real
        // length stayed under 2 % away, so it was never checked again: no countdown (owner 12-17).
        if (creditsLooked && !creditsReached && kotlin.math.abs(dur - creditsLookedFor) > 1_000) {
            TorrentEngine.note("PLAYER", "Video length changed (${creditsLookedFor / 1000}s → ${dur / 1000}s); checking the credits time again")
            creditsLooked = false
            creditsStartMs = null
            creditsUnknown = false
        }
        if (creditsLooked) return
        val v = video ?: return
        creditsLooked = true
        creditsLookedFor = dur
        val m = media
        scope.launch {
            val r = runCatching { Credits.startMs(m, v, dur) }
            creditsStartMs = r.getOrNull()
            // Only a real "nothing usable" answer, and only for a known film or episode.
            creditsUnknown = r.isSuccess && creditsStartMs == null && m != null && (m.tmdbId != null || m.imdbId != null)
            if (introMode != "OFF") introMs = runCatching { Credits.introMs(m, v, dur) }.getOrNull()
        }
    }
    private var creditsLookedFor = 0L
    private var seenBeforeCredits = false

    /** The opening, when TheIntroDB knows it (P12). */
    var introMs by mutableStateOf<LongRange?>(null)
        private set
    private var introSkipped = false

    /** "Skip intro" shows while playback is inside the opening (not while casting). */
    fun inIntro(positionMs: Long): Boolean = !castSuspended && introMs?.let { positionMs in it.first until it.last - 1_000 } == true

    fun skipIntro() {
        val end = introMs?.last ?: return
        introSkipped = true
        TorrentEngine.note("PLAYER", "Skipped the intro to ${end / 1000}s")
        seekTo(end)
    }

    /** With Skip intro set to automatic: skip once per video, when the opening starts. */
    private fun autoSkipIntro(positionMs: Long) {
        if (introSkipped || introMode != "AUTO" || !player.isPlaying) return
        val r = introMs ?: return
        if (inIntro(positionMs) && positionMs < r.first + 5_000) skipIntro()
    }

    /** Called every second: notices the credits starting (on the phone, or the TV's [positionMs]). */
    fun checkCredits(positionMs: Long) {
        val start = creditsStartMs ?: return
        if (creditsReached) return
        if (positionMs < start) { seenBeforeCredits = true; return }
        // Only once playback has been seen before the credits: right after the next episode is
        // sent to a TV, the TV still reports the last episode's position (past its credits) for a
        // moment, which marked the new episode watched and counted down to the one after it (P7).
        // On the phone the position is never stale that way, and a resume inside the credits must count (P55).
        if (!seenBeforeCredits && castSuspended) return
        // A position past the end is a stale reading (e.g. right after coming back from the background).
        val dur = durationNow()
        if (dur > 0 && positionMs > dur) return
        creditsReached = true
        val v = video ?: return
        TorrentEngine.note("PLAYER", "Reached the end credits${if (castSuspended) " on the TV" else ""}; marked as watched")
        ioScope.launch { runCatching { Library.setWatched(v, true) } }
        if (castSuspended) startCastUpNext()
    }

    /**
     * When the next episode goes to the TV (wall-clock ms), while its countdown runs. Kept here,
     * not in the UI: while casting the phone's screen is usually off, and the UI doesn't run then.
     */
    var castUpNextAt by mutableStateOf<Long?>(null)
        private set
    private var castUpNextJob: kotlinx.coroutines.Job? = null

    private fun startCastUpNext() {
        val st = Settings.current
        if (castUpNextJob != null || next == null || !st.autoPlayNext || !st.upNextAtCredits) return
        val wait = st.upNextSeconds * 1000L
        castUpNextAt = System.currentTimeMillis() + wait
        castUpNextJob = scope.launch {
            delay(wait)
            castUpNextAt = null
            castUpNextJob = null
            if (castSuspended) castNext(Platform.context)
        }
    }

    /** "Cancel" on the up-next card while casting. */
    fun cancelCastUpNext() {
        castUpNextJob?.cancel()
        castUpNextJob = null
        castUpNextAt = null
    }

    /** Near the end of an episode, start fetching the next one (same torrent) so it starts at once. */
    private fun prefetchNextIfNear() {
        if (prefetchedNext) return
        val dur = player.duration.takeIf { it > 0 } ?: return
        if (player.currentPosition < dur * 0.8) return
        val n = next ?: return
        val s = stream ?: return
        prefetchedNext = true
        if (n.infoHash == s.infoHash) {
            ioScope.launch { s.prefetchOther(n.fileIndex) }
            TorrentEngine.note("PLAYER", "Getting the start of the next episode ready")
        }
    }
    /** The video playing now (Next episode changes it), so a recreated player screen reopens this one. */
    var openedHash = ""
        private set
    var openedIndex = 0
        private set
    private var firstCueLogged = false

    /** Font files from the torrent for ASS subtitles (S4), added to libass after each reload. */
    private var torrentFonts: List<java.io.File> = emptyList()
    private var fontsAdded = false
    private var fontsLooked = false

    private fun loadTorrentFonts(s: TorrentStream, download: Boolean) {
        if (ass == null || fontsLooked && !download) return
        fontsLooked = true
        scope.launch {
            val fonts = runCatching { ExternalSubtitles.fontsFromTorrent(s, download) }.getOrDefault(emptyList())
            if (stream !== s || fonts.isEmpty()) return@launch
            // Kept with an MKV's own fonts fetched after the start (P31).
            torrentFonts = (torrentFonts + fonts).distinctBy { it.name }
            fontsAdded = false
            addFontsIfNeeded()
        }
    }

    /**
     * P31: an MKV's fonts were skipped to start sooner: fetch them now that it plays, then give them
     * to libass with the torrent's own font files (so they're added again after a reload).
     */
    private fun fetchSkippedFonts() {
        val s = stream ?: return
        if (ass == null) return
        s.fetchSkippedFonts(java.io.File(activity.cacheDir, "mkv-fonts/" + s.infoHash.take(8))) { files ->
            scope.launch {
                if (stream !== s) return@launch
                torrentFonts = (torrentFonts + files).distinctBy { it.name }
                fontsAdded = false
                addFontsIfNeeded()
            }
        }
    }

    private fun addFontsIfNeeded() {
        val a = ass ?: return
        // Your imported fonts too (S9), so ASS subtitles that name one find it.
        val fonts = (torrentFonts + FontStore.files()).distinctBy { it.name }
        if (fontsAdded || fonts.isEmpty()) return
        fontsAdded = true
        ioScope.launch {
            for (f in fonts) runCatching { a.addFont(f.name, f.readBytes()) }.onFailure { TorrentEngine.note("PLAYER", "Couldn't load font ${f.name}: ${it.message}") }
        }
    }

    /** Subtitle files attached to this video (from the torrent or the phone). */
    var externalSubs by mutableStateOf<List<ExternalSub>>(emptyList())
        private set
    /** Progress line while looking for or loading subtitle files. */
    var subtitleStatus by mutableStateOf<String?>(null)
    /** Label of the subtitle track to select once the media is rebuilt. */
    private var selectAfterReload: String? = null
    /** Subtitle files in the torrent for this video (index, path); found once tracks load. */
    var torrentSubCount by mutableStateOf(0)
        private set

    /** Attach [sub] and switch to it, keeping the playback position. */
    fun addSubtitles(sub: ExternalSub) = addSubtitles(listOf(sub))

    /** Attach [subs]; switch to [show] (null: attach only, e.g. torrent files while the video's own are fine). */
    private fun addSubtitles(subs: List<ExternalSub>, show: ExternalSub? = subs.firstOrNull()) {
        val s = stream ?: return
        if (subs.isEmpty()) return
        val merged = (externalSubs + subs).distinctBy { it.path }
        if (merged.size == externalSubs.size) {
            // Already attached: just switch to it.
            show?.let { selectExternal(ExternalSubtitles.TAG + it.label) }; return
        }
        externalSubs = merged
        ExternalSubtitles.save(activity, openedHash, openedIndex, merged)
        selectAfterReload = show?.let { ExternalSubtitles.TAG + it.label }
        if (merged.any { ExternalSubtitles.isAss(it.path) }) loadTorrentFonts(s, download = true)
        val pos = player.currentPosition
        // Reloading part-way into an MKV still playing without its index would restart it from
        // the beginning: take the index first (the reload then carries the new subtitles).
        if ((s.indexHidden || s.playerMissingIndex) && pos > 2_000) { seekWithIndex(s, pos); TorrentEngine.note("PLAYER", "Loaded subtitles: ${subs.joinToString { it.label }}"); return }
        val play = player.playWhenReady
        player.setMediaSource(ExternalSubtitles.mediaSource(s, Uri.parse("torrent://stream/" + Uri.encode(s.fileName)), merged, ass), pos)
        player.prepare()
        player.playWhenReady = play
        TorrentEngine.note("PLAYER", "Loaded subtitles: ${subs.joinToString { it.label }}")
    }

    private fun selectExternal(label: String): Boolean {
        for (g in player.currentTracks.groups) {
            if (g.type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until g.length) if (g.getTrackFormat(i).label == label) {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
                    .build()
                rememberSubtitle(g.getTrackFormat(i))
                return true
            }
        }
        return false
    }

    /** Fetch and attach the subtitle files that come with the torrent. */
    fun loadTorrentSubtitles() {
        val s = stream ?: return
        scope.launch {
            subtitleStatus = "Looking for subtitle files in the torrent…"
            val subs = runCatching { ExternalSubtitles.fetchFromTorrent(s) { msg -> scope.launch { subtitleStatus = msg } } }.getOrElse { emptyList() }
            if (subs.isEmpty()) {
                subtitleStatus = if (torrentSubCount > 0) "Couldn't download the subtitle files (no one is sharing them right now)." else "This torrent has no subtitle files for this video."
                return@launch
            }
            subtitleStatus = null
            addSubtitles(subs)
        }
    }

    // ---- Online subtitles ----

    /** Results of the last online search (null: not searched). */
    var onlineHits by mutableStateOf<List<SubtitleSearch.Hit>?>(null)
        private set
    var searchingOnline by mutableStateOf(false)
        private set
    private var lastQuery: SubtitleSearch.Query? = null
    private var autoChecked = false

    private suspend fun buildQuery(): SubtitleSearch.Query? {
        val s = stream ?: return null
        // The library match loads in the background when the player opens; give it a moment.
        repeat(20) { if (media != null) return@repeat; kotlinx.coroutines.delay(250) }
        val parsed = NameParser.parse(s.fileName)
        val v = video
        val m = media
        val hash = if (s.isComplete()) withContext(Dispatchers.IO) { SubtitleSearch.hashOf(s.file) } else null
        return SubtitleSearch.Query(
            title = m?.title ?: parsed.title,
            year = m?.year ?: parsed.year,
            imdbId = m?.imdbId,
            season = v?.season ?: parsed.season,
            episode = v?.episode ?: parsed.episode,
            fileName = s.fileName,
            hash = hash,
            language = SubtitleSearch.preferredLanguage(langs.subtitle),
        ).also { lastQuery = it }
    }

    /** Search the subtitle sites for this video; results go to [onlineHits]. */
    fun searchOnline() {
        if (searchingOnline) return
        scope.launch {
            searchingOnline = true
            subtitleStatus = "Searching for subtitles…"
            val notes = mutableListOf<String>()
            val hits = runCatching {
                val q = buildQuery() ?: return@runCatching emptyList()
                TorrentEngine.note("PLAYER", "Subtitle search: ${q.title}${if (q.isEpisode) " S${q.season}E${q.episode}" else ""} [${q.language}]${if (q.hash != null) " + file hash" else ""}")
                SubtitleSearch.search(q) { notes += it }
            }.getOrElse { notes += it.message.orEmpty(); emptyList() }
            notes.forEach { TorrentEngine.note("PLAYER", "Subtitle search · $it") }
            onlineHits = hits.take(30)
            searchingOnline = false
            subtitleStatus = if (hits.isEmpty()) {
                val q = lastQuery
                val problems = notes.filter { "result" !in it }.distinct()
                buildString {
                    append("No subtitles found")
                    if (q?.imdbId == null) append(" (this video isn't matched to a show or film in your library, so only a name search was possible)")
                    append(".")
                    if (problems.isNotEmpty()) append(" ").append(problems.joinToString(" · "))
                }
            } else null
        }
    }

    /** Download a search result and show it. */
    fun useOnline(hit: SubtitleSearch.Hit) {
        val q = lastQuery ?: return
        scope.launch {
            subtitleStatus = "Downloading ${hit.name}…"
            runCatching { SubtitleSearch.download(activity, q, hit) }
                .onSuccess { subtitleStatus = null; addSubtitles(it) }
                .onFailure { subtitleStatus = "Couldn't download it: ${it.message}"; TorrentEngine.note("PLAYER", "Subtitle download failed: ${it.message}") }
        }
    }

    /**
     * Once per video: when subtitles are wanted but the video has none in the user's language
     * (or only forced ones), use the torrent's subtitle files or the best match found online.
     */
    private fun autoFindSubtitles(tracks: Tracks) {
        if (autoChecked || tracks.groups.none { it.type == C.TRACK_TYPE_VIDEO }) return
        autoChecked = true
        val p = Settings.current
        val s = stream ?: return
        // ASS files attached earlier (saved for this video): their fonts, if already downloaded.
        if (externalSubs.any { ExternalSubtitles.isAss(it.path) }) loadTorrentFonts(s, download = false)
        if (!langs.subtitlesOn) return
        val lang = SubtitleSearch.preferredLanguage(langs.subtitle)
        val text = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        fun anyFull(ass: Boolean) = text.any { g ->
            (0 until g.length).any { i -> val f = g.getTrackFormat(i); g.isTrackSupported(i) && !isForced(f) && (!ass || isAss(f)) && (f.language == null || f.language == "und" || SubtitleSearch.sameLanguage(f.language, lang)) }
        }
        val hasFull = anyFull(false)
        val prefs = activity.getSharedPreferences("external_subs", Context.MODE_PRIVATE)
        val torrentKey = "torrent-tried:$openedHash:$openedIndex"
        val tryTorrent = externalSubs.isEmpty() && !prefs.getBoolean(torrentKey, false) && runCatching { ExternalSubtitles.inTorrent(s).isNotEmpty() }.getOrDefault(false)
        val key = "auto-tried:$openedHash:$openedIndex"
        val tryOnline = p.autoSubtitles && externalSubs.isEmpty() && !hasFull && !prefs.getBoolean(key, false)
        if (!tryTorrent && !tryOnline) return
        if (tryTorrent) prefs.edit().putBoolean(torrentKey, true).apply()
        if (tryOnline) prefs.edit().putBoolean(key, true).apply()
        scope.launch {
            // S3: subtitle files that come with the torrent are always attached (so they're in the
            // list), and shown when the video has none in your language, or (Prefer styled) when
            // they're ASS and the video's aren't. A track you picked for this video stays.
            if (tryTorrent) {
                subtitleStatus = "Loading the torrent's subtitles…"
                val fromTorrent = runCatching { ExternalSubtitles.fetchFromTorrent(s) { msg -> scope.launch { subtitleStatus = msg } } }.getOrElse { emptyList() }
                subtitleStatus = null
                if (stream !== s) return@launch
                val best = ExternalSubtitles.best(fromTorrent, lang, p.preferAss)
                val show = best?.takeIf {
                    SubtitlePicks.get(openedHash, openedIndex) == null &&
                        (!hasFull || (p.preferAss && ExternalSubtitles.isAss(it.path) && !anyFull(true)))
                }
                if (fromTorrent.isNotEmpty()) {
                    TorrentEngine.note("PLAYER", "Attached ${fromTorrent.size} subtitle file(s) from the torrent" + (show?.let { "; showing ${it.label}" } ?: ""))
                    addSubtitles(fromTorrent, show)
                }
                if (show != null || !tryOnline) return@launch
            }
            subtitleStatus = "Finding subtitles…"
            TorrentEngine.note("PLAYER", "No full subtitles in your language in this video; looking for some")
            val q = buildQuery() ?: run { subtitleStatus = null; return@launch }
            val notes = mutableListOf<String>()
            val hits = runCatching { SubtitleSearch.search(q) { notes += it } }.getOrElse { emptyList() }
            notes.forEach { TorrentEngine.note("PLAYER", "Subtitle search · $it") }
            onlineHits = hits.take(30)
            val best = hits.firstOrNull { SubtitleSearch.sameLanguage(it.language, lang) }
            if (best == null) {
                subtitleStatus = "No subtitles found online for this video."
                return@launch
            }
            TorrentEngine.note("PLAYER", "Best subtitle match: ${best.name} (${best.provider}${if (best.hashMatch) ", exact file match" else ""}, score ${"%.1f".format(best.score)})")
            runCatching { SubtitleSearch.download(activity, q, best) }
                .onSuccess { subtitleStatus = null; addSubtitles(it) }
                .onFailure { subtitleStatus = "Couldn't download subtitles: ${it.message}"; TorrentEngine.note("PLAYER", "Subtitle download failed: ${it.message}") }
        }
    }

    /** Import a subtitle file picked on the phone. */
    fun loadSubtitleFile(uri: Uri) {
        scope.launch {
            subtitleStatus = "Loading subtitles…"
            runCatching { ExternalSubtitles.importFromPhone(activity, uri) }
                .onSuccess { subtitleStatus = null; addSubtitles(it) }
                .onFailure { subtitleStatus = "Couldn't load that file: ${it.message}" }
        }
    }

    /** Text track formats of the current video. */
    val onlyForcedSubtitles: Boolean
        get() {
            val all = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { g -> (0 until g.length).map { g.getTrackFormat(it) } }
            return all.isNotEmpty() && all.all { isForced(it) }
        }

    /** Forced flag, or a label saying forced / Signs / Songs (S10): only the odd line. */
    private fun isForced(f: Format) = SubtitleChoice.isPartial(f.label, f.selectionFlags and C.SELECTION_FLAG_FORCED != 0)
    private var subtitlesChecked = false

    /**
     * Once per video: log the subtitle tracks, then let [SubtitleChoice.better] swap a partial
     * pick (forced / Signs / Songs, which look like no subtitles at all) for a full track, a plain
     * one for styled ASS (S4), or an unlabelled one for "Full"/"Dialogue" (S10).
     */
    private fun checkSubtitles(tracks: Tracks) {
        selectAfterReload?.let { if (selectExternal(it)) selectAfterReload = null; return }
        val text = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        if (!subtitlesChecked && text.isEmpty() && tracks.groups.isNotEmpty()) {
            stream?.let { s -> torrentSubCount = runCatching { ExternalSubtitles.inTorrent(s).size }.getOrDefault(0) }
        }
        if (subtitlesChecked || text.isEmpty()) return
        subtitlesChecked = true
        fun forced(f: Format) = isForced(f)
        stream?.let { s -> torrentSubCount = runCatching { ExternalSubtitles.inTorrent(s).size }.getOrDefault(0) }
        val all = text.flatMap { g -> (0 until g.length).map { Triple(g, it, g.getTrackFormat(it)) } }
        TorrentEngine.note("PLAYER", "Subtitle tracks: " + all.joinToString("; ") { (g, i, f) ->
            listOfNotNull(f.label, f.language, f.sampleMimeType?.substringAfter('/'), "partial".takeIf { forced(f) },
                "default".takeIf { f.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0 },
                "unsupported".takeIf { !g.isTrackSupported(i) }, "SELECTED".takeIf { g.isTrackSelected(i) }).joinToString(" ")
        } + if (subtitlesDisabled) " (subtitles switched off)" else "")
        if (subtitlesDisabled || !langs.subtitlesOn) return
        // A track you picked for this video stays (S4/S10).
        if (SubtitlePicks.get(openedHash, openedIndex) != null) return
        val p = Settings.current
        val pickedAt = all.indexOfFirst { (g, i, _) -> g.isTrackSelected(i) }.takeIf { it >= 0 }
        val choices = all.map { (g, i, f) -> SubtitleChoice.Track(f.language, f.label, f.selectionFlags and C.SELECTION_FLAG_FORCED != 0, isAss(f), g.isTrackSupported(i)) }
        val (best, why) = SubtitleChoice.better(choices, pickedAt, langs.subtitle.ifBlank { Locale.getDefault().language }, p.preferFullSubtitles, p.preferAss) ?: return
        val b = all[best]
        TorrentEngine.note("PLAYER", "Showing subtitles \"${b.third.label ?: b.third.language}\" instead of " +
            (pickedAt?.let { "\"${all[it].third.label ?: all[it].third.language}\"" } ?: "none") + ": $why")
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(b.first.mediaTrackGroup, b.second))
            .build()
    }

    private fun isAss(f: Format) = f.sampleMimeType == MimeTypes.TEXT_SSA || f.codecs == MimeTypes.TEXT_SSA

    /** Default speed, zoom and language/subtitle preferences from Settings (once per screen). */
    private fun applyPreferences() {
        if (preferencesApplied) return
        preferencesApplied = true
        val p = Settings.current
        changeSpeed(p.defaultSpeed)
        resizeMode = when (p.defaultResize) {
            "ZOOM" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            "STRETCH" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
    }

    /** Audio/subtitle languages for the video being opened (anime can have its own, S7). */
    private var langs = Settings.current.languagesFor(false)

    /** Skip intro for this video: OFF, BUTTON or AUTO (the show's own, then anime's, then Settings). */
    var introMode by mutableStateOf(Settings.current.skipIntro)
        private set

    /** Settings' skip intro changed from the player: applies now unless this show has its own. */
    fun changeIntroMode(mode: String) {
        if (showPrefs.skipIntro == null && media?.anime != true) introMode = mode
    }

    /** This show's own video settings (P13); empty when it has none. */
    var showPrefs by mutableStateOf(ShowPrefs())
        private set

    private fun applyLanguages(m: MediaEntity?) {
        val anime = m?.anime == true
        val choices = VideoChoices.forTitle(anime, m?.let { ShowPrefs.key(it.id, it.imdbId, it.tmdbId) })
        val show = choices.show
        showPrefs = show
        introMode = choices.introMode
        val l = choices.languages
        langs = l
        if (anime) TorrentEngine.debug("PLAYER", "Anime: audio ${l.audio.ifBlank { "any" }}, subtitles ${if (l.subtitlesOn) l.subtitle.ifBlank { "on" } else "off"}")
        if (!show.isEmpty) {
            TorrentEngine.debug("PLAYER", "Show's own settings: ${show.toJson()}")
            show.speed?.let { changeSpeed(it) }
            show.resize?.let { r ->
                resizeMode = when (r) {
                    "ZOOM" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    "STRETCH" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
            }
        }
        val b = player.trackSelectionParameters.buildUpon()
        b.setPreferredAudioLanguage(l.audio.ifBlank { null })
        // Forced tracks only show foreign-language lines; prefer full subtitles when they're on.
        // Off (S10): the file's default wins, forced or not.
        b.setIgnoredTextSelectionFlags(if (Settings.current.preferFullSubtitles) C.SELECTION_FLAG_FORCED else 0)
        if (l.subtitlesOn) {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            b.setPreferredTextLanguage(l.subtitle.ifBlank { Locale.getDefault().language })
            b.setSelectUndeterminedTextLanguage(true)
        } else {
            // Anime or this show set to "Off" turns them off; otherwise as before (only flagged tracks).
            if (choices.subtitlesOff) b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            b.setPreferredTextLanguage(l.subtitle.ifBlank { null })
            b.setSelectUndeterminedTextLanguage(false)
        }
        player.trackSelectionParameters = b.build()
    }

    /** What a TV needs to play the current video from this phone; null when not on Wi-Fi. */
    fun castMedia(context: Context): io.github.aeradawn.riptide.cast.CastManager.Media? {
        val s = stream ?: return null
        val url = io.github.aeradawn.riptide.cast.StreamServer.urlFor(context, s) ?: return null
        return io.github.aeradawn.riptide.cast.CastManager.Media(
            url = url,
            mime = io.github.aeradawn.riptide.cast.StreamServer.mimeFor(s.fileName),
            title = title,
            subtitle = subtitle,
            imageUrl = media?.backdropUrl ?: media?.posterUrl,
            startMs = player.currentPosition,
            durationMs = player.duration.coerceAtLeast(0),
            stream = s,
            fileName = s.fileName,
            subtitles = selectedSubtitles(),
        )
    }

    /** The subtitle track currently showing, if any. */
    fun selectedSubtitles(): io.github.aeradawn.riptide.cast.CastManager.SubtitlePick? {
        if (subtitlesDisabled) return null
        var ordinal = 0
        for (g in player.currentTracks.groups) {
            if (g.type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until g.length) {
                if (g.isTrackSelected(i)) {
                    val f = g.getTrackFormat(i)
                    return io.github.aeradawn.riptide.cast.CastManager.SubtitlePick(
                        f.id, f.language, f.label, ordinal,
                        forced = isForced(f),
                        file = ExternalSubtitles.pathFor(externalSubs, f.label),
                    )
                }
                ordinal++
            }
        }
        return null
    }

    val fileName: String? get() = stream?.fileName

    /** The open torrent stream (for the file-details readout). */
    val currentStream: TorrentStream? get() = stream

    /** Decoder details for the file-details readout: picture and sound. Main thread only. */
    fun decoderInfo(): List<String> = runCatching {
        fun codec(mime: String?, codecs: String?): String {
            val m = (mime ?: "").substringAfter('/').lowercase()
            return when {
                m.contains("avc") || codecs?.startsWith("avc") == true -> "H.264"
                m.contains("hevc") || codecs?.startsWith("hvc") == true || codecs?.startsWith("hev") == true -> "H.265"
                m.contains("av01") || m == "av1" -> "AV1"
                m.contains("vp9") -> "VP9"
                m.contains("mp4a") || m == "aac" -> "AAC"
                m.contains("eac3") -> "E-AC-3"
                m.contains("ac3") -> "AC-3"
                m.contains("dts") -> "DTS"
                m.contains("opus") -> "Opus"
                m.contains("mpeg") && mime?.startsWith("audio") == true -> "MP3"
                m.contains("flac") -> "FLAC"
                m.isNotEmpty() -> m.uppercase()
                else -> codecs ?: "?"
            }
        }
        val v = player.videoFormat
        val a = player.audioFormat
        listOfNotNull(
            v?.let {
                listOfNotNull(
                    if (it.width > 0) "${it.width}×${it.height}" else null,
                    codec(it.sampleMimeType, it.codecs),
                    if (it.frameRate > 0) "%.3g fps".format(java.util.Locale.US, it.frameRate) else null,
                    if (it.bitrate > 0) "%.1f Mb/s".format(java.util.Locale.US, it.bitrate / 1_000_000.0) else null,
                ).joinToString(" · ")
            },
            a?.let {
                listOfNotNull(
                    codec(it.sampleMimeType, it.codecs),
                    if (it.channelCount > 0) when (it.channelCount) { 1 -> "mono"; 2 -> "stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> "${it.channelCount} ch" } else null,
                    if (it.sampleRate > 0) "${it.sampleRate / 1000} kHz" else null,
                    it.language,
                ).joinToString(" · ")
            },
            // Decoders: hardware ones are named after the chip ("c2.qti…", "OMX.…"); software ones
            // are Google's or FFmpeg ("c2.android…", "OMX.google…", "ffmpeg").
            videoDecoder?.let { d -> "video decoder: $d (${if (d.contains("android", true) || d.contains("google", true) || d.contains("ffmpeg", true)) "software" else "hardware"})" },
            audioDecoder?.let { d -> "audio decoder: $d" },
            "ExoPlayer · ${player.videoSize.width}×${player.videoSize.height} out · $droppedFrames dropped frames · ${player.playbackParameters.speed}×",
            run {
                val rt = Runtime.getRuntime()
                "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}) · " +
                    "${rt.availableProcessors()} cores · RAM ${(rt.totalMemory() - rt.freeMemory()) / 1048576}/${rt.maxMemory() / 1048576} MB"
            },
        )
    }.getOrDefault(emptyList())

    @Volatile private var shownCue: String? = null

    /** For the beta self-test. */
    private val probe = object : PlayerProbe {
        override val stream get() = this@PlayerController.stream
        override val positionMs get() = probeState.first
        override val durationMs get() = probeState.second
        override val playing get() = probeState.third
        override val error get() = this@PlayerController.error
        override val shownSubtitle get() = shownCue
        override val subtitlesOn get() = probeSubs
        override fun seekTo(ms: Long) { activity.runOnUiThread { this@PlayerController.seekTo(ms) } }
        override fun pause() { activity.runOnUiThread { player.pause() } }
        override fun play() { activity.runOnUiThread { player.play() } }
        override fun loadSubtitleFile(file: java.io.File) {
            activity.runOnUiThread { addSubtitles(ExternalSub(file.absolutePath, "Self-test", "en")) }
        }
        override fun close() {
            activity.runOnUiThread {
                // Forget the subtitles the test attached, then leave.
                ExternalSubtitles.save(activity, openedHash, openedIndex, emptyList())
                activity.finish()
            }
        }
    }
    /** The activity is going away: the self-test no longer has this player (unless another took over). */
    fun detachTestProbe() { if (TestHooks.player === probe) TestHooks.player = null }

    /** Player state copied on the main thread each second, for the self-test's thread. */
    @Volatile private var probeState = Triple(0L, 0L, false)
    @Volatile private var probeSubs = false

    /**
     * Opened by the self-test: nothing is saved (resume, watched, watch history), not even the
     * last save as the player closes, which lands after the test has finished.
     */
    @Volatile private var underTest = TestHooks.noSave

    fun saveProgress() {
        if (TestHooks.noSave) underTest = true
        if (underTest) return
        val v = video ?: return
        // While casting the phone's player is stopped: the TV's position is the real one.
        val pos = positionNow()
        val dur = durationNow()
        if (dur <= 0) return
        val credits = creditsStartMs
        ioScope.launch { runCatching { Library.saveProgress(v, pos, dur, credits) } }
    }

    private var castSuspended = false
    /** Playing on a TV (the phone's position and length aren't the video's). */
    val casting get() = castSuspended

    /**
     * While a TV plays, stop this phone's player completely. A paused player keeps buffering,
     * and its reads would pull the torrent's downloading back to where the phone stopped,
     * fighting the TV's conversion (slow starts, skips that never arrive).
     */
    fun suspendForCast() {
        if (castSuspended) return
        castSuspended = true
        saveProgress()
        player.pause()
        player.stop()
    }

    /** Cast ended without handing back a position: just make the phone player usable again. */
    fun readyAfterCast() {
        if (!castSuspended) return
        castSuspended = false
        player.prepare()
    }

    /** Back from the TV: pick up on the phone where the TV got to. */
    fun resumeAfterCast(positionMs: Long) {
        if (castSuspended) {
            castSuspended = false
            player.prepare()
        }
        seekTo(positionMs)
        player.play()
    }

    fun togglePlay() {
        when {
            playbackState == Player.STATE_ENDED -> { player.seekTo(0); player.play() }
            player.isPlaying -> player.pause()
            else -> player.play()
        }
    }

    fun seekBy(ms: Long) {
        val dur = player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        seekTo((player.currentPosition + ms).coerceIn(0, dur))
    }

    fun seekTo(ms: Long) {
        // An MKV started without its seek index can't seek yet: fetch the index, then reload at ms.
        stream?.takeIf { it.indexHidden || it.playerMissingIndex }?.let { seekWithIndex(it, ms); return }
        // Ask for the pieces at the new place now, rather than when the player gets round to reading there.
        val dur = player.duration
        if (dur > 0) stream?.expectSoon(ms.toDouble() / dur)
        player.seekTo(ms)
    }

    private var indexSeekTarget = -1L
    private var indexSeekJob: kotlinx.coroutines.Job? = null

    /**
     * The first seek in an MKV that started without its index: wait for the index (fetched now,
     * at exactly where the header says it is), then reload the video at [ms] so the player reads
     * it. Later seeks during the wait just move the target.
     */
    private fun seekWithIndex(s: TorrentStream, ms: Long) {
        indexSeekTarget = ms
        if (indexSeekJob?.isActive == true) return
        val play = player.playWhenReady
        player.pause()
        indexSeekJob = scope.launch {
            val t0 = System.currentTimeMillis()
            withContext(Dispatchers.IO) { s.fetchIndex() }
            // Past 30 s, reload anyway: the player then waits for the index itself (with its
            // own buffering spinner) instead of sitting paused here.
            while (stream === s && System.currentTimeMillis() - t0 < 30_000 && !withContext(Dispatchers.IO) { s.indexReady() }) delay(150)
            if (stream !== s) return@launch
            withContext(Dispatchers.IO) { s.revealIndex() }
            s.playerMissingIndex = false
            val dur = player.duration
            if (dur > 0) s.expectSoon(indexSeekTarget.toDouble() / dur)
            TorrentEngine.note("PLAYER", "Seek index ready after ${System.currentTimeMillis() - t0}ms; reloading at ${indexSeekTarget / 1000}s")
            player.setMediaSource(ExternalSubtitles.mediaSource(s, Uri.parse("torrent://stream/" + Uri.encode(s.fileName)), externalSubs, ass), indexSeekTarget)
            player.prepare()
            player.playWhenReady = play
        }
    }

    /**
     * P13: keep the current speed, picture, audio and subtitles as this show's own (player's
     * More menu). Returns false when the video isn't in the library.
     */
    fun keepForShow(): Boolean {
        val m = media ?: return false
        val key = ShowPrefs.key(m.id, m.imdbId, m.tmdbId)
        fun selected(type: Int): Format? = player.currentTracks.groups.firstOrNull { it.type == type && it.isSelected }
            ?.let { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it) } }
        fun lang(f: Format?) = f?.language?.takeIf { it.isNotBlank() && it != C.LANGUAGE_UNDETERMINED }
        val text = selected(C.TRACK_TYPE_TEXT)
        val old = ShowPrefsStore.get(key)
        val next = old.copy(
            speed = speed,
            resize = when (resizeMode) {
                AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "ZOOM"
                AspectRatioFrameLayout.RESIZE_MODE_FILL -> "STRETCH"
                else -> "FIT"
            },
            audioLanguage = lang(selected(C.TRACK_TYPE_AUDIO)) ?: old.audioLanguage,
            subtitleLanguage = lang(text) ?: old.subtitleLanguage,
            subtitles = if (text != null) "ON" else "OFF",
            look = look,
            effect = effect,
        )
        ShowPrefsStore.set(key, next)
        showPrefs = next
        TorrentEngine.note("PLAYER", "Kept for this show: ${next.toJson()}")
        return true
    }

    fun changeSpeed(value: Float) {
        player.setPlaybackSpeed(value)
        speed = value
    }

    /** FIT / ZOOM / STRETCH, for the Picture panel. */
    val resizeName: String
        get() = when (resizeMode) {
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "ZOOM"
            AspectRatioFrameLayout.RESIZE_MODE_FILL -> "STRETCH"
            else -> "FIT"
        }

    fun resizeTo(name: String) {
        resizeMode = when (name) {
            "ZOOM" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            "STRETCH" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
    }

    // R1: colour looks (presets and imported LUTs), run as Media3 video effects.
    /** The look playing ([PictureLooks] id). */
    var look by mutableStateOf(PictureLooks.OFF)
        private set
    /** The shader effect playing ([PictureEffects] id), after the look. */
    var effect by mutableStateOf(PictureEffects.OFF)
        private set
    /** Last import/look message for the Picture panel. */
    var lookNote by mutableStateOf<String?>(null)
        private set
    /** True once the effects pipeline is set up; until then video goes straight to the screen (no GPU pass). */
    private var effectsReady = false

    val isHdr: Boolean
        get() = player.videoFormat?.colorInfo?.let { androidx.media3.common.ColorInfo.isTransferHdr(it) } == true

    private fun lookEffects(id: String): List<androidx.media3.common.Effect> =
        VideoLooks.effects(id) ?: emptyList<androidx.media3.common.Effect>().also { lookNote = "That LUT file is missing; playing the original colours." }

    private val anyEffect get() = look != PictureLooks.OFF || effect != PictureEffects.OFF

    /** Look first, then the shader effect. */
    private fun videoEffects(): List<androidx.media3.common.Effect> {
        VideoFx.assets = activity.assets
        val m = activity.resources.displayMetrics
        VideoFx.display = maxOf(m.widthPixels, m.heightPixels) to minOf(m.widthPixels, m.heightPixels)
        return lookEffects(look) + VideoFx.effects(effect)
    }

    /** Before prepare(): the pipeline only starts with the player, so set it up now when a look or effect is on. */
    private fun prepareLook(id: String, fx: String) {
        look = id
        effect = PictureEffects.get(fx)?.id ?: PictureEffects.OFF
        if (!anyEffect && !effectsReady) return
        // The video renderer takes a new pipeline only after a reset; stop() resets it.
        if (!effectsReady && loadedStream != null) player.stop()
        player.setVideoEffects(videoEffects())
        effectsReady = true
        TorrentEngine.debug("PLAYER", "Look: ${PictureLooks.label(look)}, effect: ${PictureEffects.label(effect)}")
    }

    fun chooseLook(id: String) {
        if (id == look) return
        look = id
        lookNote = null
        TorrentEngine.debug("PLAYER", "Look: ${PictureLooks.label(id)}")
        applyEffects()
    }

    fun chooseEffect(id: String) {
        if (id == effect) return
        effect = id
        TorrentEngine.debug("PLAYER", "Effect: ${PictureEffects.label(id)}")
        applyEffects()
    }

    private fun applyEffects() {
        if (effectsReady) { player.setVideoEffects(videoEffects()); return }
        if (!anyEffect) return
        // First look/effect this video: restart the player where it is, so the pipeline starts.
        val pos = player.currentPosition
        val play = player.playWhenReady
        player.setVideoEffects(videoEffects())
        effectsReady = true
        player.stop()
        player.prepare()
        seekTo(pos)
        player.playWhenReady = play
    }

    /** Copies a .cube file into the app, checks it, and plays with it. */
    fun importLut(uri: Uri) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val cr = activity.contentResolver
                    val name = cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "LUT"
                    val bytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: error("Couldn't open the file.")
                    require(bytes.size <= 20_000_000) { "That file is too big for a LUT." }
                    LutStore.import(name, bytes)
                }
            }
            result.onSuccess { name ->
                lookNote = "Imported $name."
                TorrentEngine.note("PLAYER", "Imported LUT $name")
                chooseLook(PictureLooks.lutId(name))
            }.onFailure { e ->
                lookNote = if (e is IllegalArgumentException) e.message else "Couldn't import that file."
                TorrentEngine.note("PLAYER", "LUT import failed: ${e.message}")
            }
        }
    }

    /** An mpv (//!HOOK) or libretro .glsl shader, checked, saved and turned on. */
    fun importShader(uri: Uri) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val cr = activity.contentResolver
                    val name = cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Shader"
                    val bytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: error("Couldn't open the file.")
                    require(bytes.size <= 2_000_000) { "That file is too big for a shader." }
                    ShaderStore.import(name, String(bytes))
                }
            }
            result.onSuccess { name ->
                lookNote = "Imported $name."
                TorrentEngine.note("PLAYER", "Imported shader $name")
                chooseEffect(PictureEffects.shaderId(name))
            }.onFailure { e ->
                lookNote = if (e is IllegalArgumentException) e.message else "Couldn't import that file."
                TorrentEngine.note("PLAYER", "Shader import failed: ${e.message}")
            }
        }
    }

    fun removeShader(name: String) {
        if (effect == PictureEffects.shaderId(name)) chooseEffect(PictureEffects.OFF)
        ShaderStore.remove(name)
        lookNote = "Removed $name."
    }

    fun removeLut(name: String) {
        if (look == PictureLooks.lutId(name)) chooseLook(PictureLooks.OFF)
        LutStore.remove(name)
        lookNote = "Removed $name."
    }

    /** Fit → Zoom → Stretch. Returns the new mode's name. */
    fun cycleResize(): String {
        resizeMode = when (resizeMode) {
            AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        return resizeLabel
    }

    val resizeLabel: String
        get() = when (resizeMode) {
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "Zoom"
            AspectRatioFrameLayout.RESIZE_MODE_FILL -> "Stretch"
            else -> "Fit"
        }

    /**
     * While casting: send the next episode to the same TV. The phone loads it (to learn its
     * length and tracks, so subtitles carry over) without playing, then hands it to the TV.
     */
    /** The stream the player has been given (open() hands it over a moment after it's called). */
    @Volatile private var loadedStream: TorrentStream? = null

    fun castNext(context: Context) {
        val n = next ?: return
        cancelCastUpNext()
        val device = io.github.aeradawn.riptide.cast.CastManager.currentDevice ?: return
        video?.let { v -> ioScope.launch { runCatching { Library.setWatched(v, true) } } }
        resumedFrom = null
        scope.launch {
            try {
                val t = withContext(Dispatchers.IO) { TorrentStore.load(n.infoHash) } ?: return@launch
                val s = TorrentEngine.openStream(t, n.fileIndex)
                castSuspended = false
                open(s, n.infoHash, n.fileIndex, forCast = true)
                // Wait until the player knows the video (length and tracks), at most 30 s.
                // Until open() has handed the player the new episode it still reports the last
                // one's length and tracks (which sent the wrong subtitles to the TV).
                val deadline = System.currentTimeMillis() + 30_000
                while (System.currentTimeMillis() < deadline && (loadedStream !== s || player.duration <= 0 || player.duration == C.TIME_UNSET || player.currentTracks.isEmpty)) delay(250)
                val media = castMedia(context)?.copy(startMs = 0) ?: return@launch
                suspendForCast()
                io.github.aeradawn.riptide.cast.StreamServer.stream = s
                io.github.aeradawn.riptide.cast.CastManager.cast(context, device, media)
                TorrentEngine.note("CAST", "Sent the next episode to ${device.name}")
            } catch (e: Exception) {
                error = e.message
            }
        }
    }

    private var handleReopenAt = 0L

    /** P36: open the video that was playing again, on a fresh stream, where it was. */
    private fun reopenSame(hash: String, index: Int) {
        saveProgress()
        scope.launch {
            try {
                val t = withContext(Dispatchers.IO) { TorrentStore.load(hash) } ?: return@launch
                // openStream waits for the removal to finish before adding the torrent back.
                val s = TorrentEngine.openStream(t, index)
                open(s, hash, index)
            } catch (e: Exception) {
                error = e.message
            }
        }
    }

    fun playNext() {
        val n = next ?: return
        saveProgress()
        resumedFrom = null
        scope.launch {
            try {
                val t = withContext(Dispatchers.IO) { TorrentStore.load(n.infoHash) } ?: return@launch
                val s = TorrentEngine.openStream(t, n.fileIndex)
                open(s, n.infoHash, n.fileIndex)
            } catch (e: Exception) {
                error = e.message
            }
        }
    }

    // ---- Tracks ----

    fun tracks(type: Int): List<TrackOption> {
        val out = mutableListOf<TrackOption>()
        var n = 1
        for (g in player.currentTracks.groups) {
            if (g.type != type) continue
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                out += TrackOption(g, i, describe(g.getTrackFormat(i), n++), g.isTrackSelected(i))
            }
        }
        return out
    }

    fun select(option: TrackOption) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(option.group.type, false)
            .setOverrideForType(TrackSelectionOverride(option.group.mediaTrackGroup, option.index))
            .build()
        if (option.group.type == C.TRACK_TYPE_TEXT) rememberSubtitle(option.group.getTrackFormat(option.index))
    }

    fun subtitlesOff() {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        SubtitlePicks.set(openedHash, openedIndex, SubtitlePicks.Pick(true, null, null, -1))
    }

    private fun textFormats(): List<Format> =
        player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { g -> (0 until g.length).map { g.getTrackFormat(it) } }

    /** Save the subtitle track you picked for this video (S1): a reload rebuilds the tracks and drops it. */
    private fun rememberSubtitle(f: Format) {
        val ordinal = textFormats().indexOfFirst { it.id == f.id && it.label == f.label }
        SubtitlePicks.set(openedHash, openedIndex, SubtitlePicks.Pick(false, f.language, f.label, ordinal))
    }

    /** Put back the saved subtitle pick when the tracks change (reload, new subtitles, reopening). */
    private fun restoreSubtitlePick(tracks: Tracks) {
        if (selectAfterReload != null) return
        val pick = SubtitlePicks.get(openedHash, openedIndex) ?: return
        if (pick.off) {
            if (!subtitlesDisabled) player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            return
        }
        val all = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { g -> (0 until g.length).map { g to it } }
        if (all.isEmpty()) return
        val at = SubtitlePicks.match(pick, all.map { (g, i) -> g.getTrackFormat(i).let { SubtitlePicks.Track(it.language, it.label) } }) ?: return
        val (g, i) = all[at]
        if (g.isTrackSelected(i) && !subtitlesDisabled) return
        TorrentEngine.note("PLAYER", "Putting back your subtitles (${pick.label ?: pick.language ?: "track ${pick.ordinal + 1}"})")
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
            .build()
    }

    val subtitlesDisabled: Boolean
        get() = C.TRACK_TYPE_TEXT in player.trackSelectionParameters.disabledTrackTypes

    private fun describe(f: Format, n: Int): String {
        val lang = f.language?.takeIf { it != "und" }?.let { Locale.forLanguageTag(it).displayLanguage.takeIf { d -> d.isNotBlank() } ?: it }
        val name = f.label ?: lang ?: "Track $n"
        val extra = buildList {
            if (lang != null && f.label != null && !f.label!!.contains(lang, true)) add(lang)
            when (f.channelCount) {
                1 -> add("Mono"); 2 -> add("Stereo"); 6 -> add("5.1"); 8 -> add("7.1")
            }
            (if (f.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES) f.codecs else f.sampleMimeType)?.substringAfter('/')?.uppercase()?.let { mime ->
                add(
                    when {
                        "EAC3" in mime -> "Dolby Digital+"
                        "AC3" in mime -> "Dolby Digital"
                        "DTS" in mime -> "DTS"
                        "TRUEHD" in mime -> "TrueHD"
                        "SUBRIP" in mime || "X-SUBRIP" in mime -> "SRT"
                        "X-SSA" in mime || "SSA" in mime -> "ASS"
                        "PGS" in mime -> "PGS"
                        else -> mime.removePrefix("X-").take(10)
                    }
                )
            }
            if (isForced(f)) add("foreign-language lines only")
        }
        val shown = if (ExternalSubtitles.isExternal(name)) name.removePrefix(ExternalSubtitles.TAG) else name
        return if (extra.isEmpty()) shown else "$shown · ${extra.joinToString(" · ")}"
    }

    // ---- Gestures ----

    /** Change volume by [delta] (fraction of full range); returns the new level 0..1. */
    fun adjustVolume(delta: Float): Float {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        volumeLevel = (volumeLevel + delta).coerceIn(0f, 1f)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (volumeLevel * max).toInt(), 0)
        return volumeLevel
    }

    /** Change screen brightness for this window; returns the new level 0..1. */
    fun adjustBrightness(delta: Float): Float {
        val attrs = activity.window.attributes
        val current = attrs.screenBrightness.takeIf { it >= 0 } ?: 0.5f
        attrs.screenBrightness = (current + delta).coerceIn(0.02f, 1f)
        activity.window.attributes = attrs
        return attrs.screenBrightness
    }

    // ---- P53: slow swarm ----

    /** The swarm can't keep up with this video and you haven't chosen yet: the notice shows. */
    var slowNotice by mutableStateOf<SlowSwarm.Verdict?>(null)
        private set
    /** Holding playback until enough is on disk to play to the end ("Buffer first"). */
    var bufferingFirst by mutableStateOf<SlowSwarm.Verdict?>(null)
        private set
    private enum class SlowChoice { NONE, BUFFER, ANYWAY }
    private var slowChoice = SlowChoice.NONE
    private val slowMeter = SlowSwarm.Meter()
    /** After a stall on a slow swarm: held (paused) since, until 30 s of video is on disk. */
    private var stallHoldSince = 0L
    private var stallSince = 0L

    private fun resetSlowSwarm() {
        slowNotice = null; bufferingFirst = null; slowChoice = SlowChoice.NONE
        slowMeter.clear(); stallHoldSince = 0L; stallSince = 0L; slowStallSince = 0L
    }

    /** P58: when playback started waiting in the current stall (0 = not stalled). */
    private var slowStallSince = 0L
    /** P58: the slow-swarm card shows only after a stall this long. */
    private val SLOW_CARD_AFTER_STALL_MS = 60_000L

    /** Once a second, with fresh [stats]. */
    private fun checkSlowSwarm(s: TorrentStream) {
        val st = stats ?: return
        if (st.complete || st.fileLength <= 0) { if (slowNotice != null || bufferingFirst != null) resetSlowSwarm(); return }
        slowMeter.add(st.downloadRate.toLong())
        if (!slowMeter.ready) return
        val dur = player.duration.takeIf { it > 0 } ?: return
        val v = SlowSwarm.assess(st.fileLength, dur, player.currentPosition, slowMeter.average, st.bufferedAheadBytes)
        bufferingFirst?.let {
            if (v == null || v.waitSec == 0L) {
                bufferingFirst = null
                TorrentEngine.note("PLAYER", "Slow swarm: enough on disk now (${st.bufferedAheadBytes / 1048576} MB ahead), playing (P53)")
                player.play()
            } else bufferingFirst = v
            return
        }
        if (v == null) { slowNotice = null; stallHoldSince = 0L; slowStallSince = 0L; return }
        when (slowChoice) {
            SlowChoice.NONE -> {
                // P58 (owner 12-18): only after playback has been stuck waiting for 60 s in a row; the
                // swarm's average alone fired at start-up and after short dips (GoT 4K: at 0:21 of a start).
                if (slowNotice == null) {
                    val now = System.currentTimeMillis()
                    val stuck = player.playbackState == Player.STATE_BUFFERING && player.playWhenReady
                    if (!stuck) { slowStallSince = 0L; return }
                    if (slowStallSince == 0L) slowStallSince = now
                    if (now - slowStallSince < SLOW_CARD_AFTER_STALL_MS) return
                }
                if (slowNotice == null) TorrentEngine.note("PLAYER", "Slow swarm: ${s.fileName} needs ${SlowSwarm.speed(v.bitrate)}, the swarm sends ${SlowSwarm.speed(v.rate)}; " +
                    "${v.needAhead / 1048576} MB ahead would play it through (${SlowSwarm.waitText(v.waitSec)}) (P53)")
                slowNotice = v
            }
            SlowChoice.ANYWAY -> holdAfterStall(v, st.bufferedAheadBytes)
            SlowChoice.BUFFER -> {}
        }
    }

    /**
     * Playing anyway on a slow swarm: ExoPlayer restarts after 5 s of buffer, which a slow swarm
     * drains again at once (stall, 5 s, stall...). After a stall of 3 s, pause until 30 s of video
     * is on disk ahead (2 min at the most), then play: fewer, longer waits.
     */
    private fun holdAfterStall(v: SlowSwarm.Verdict, ahead: Long) {
        val now = System.currentTimeMillis()
        if (stallHoldSince > 0) {
            if (ahead >= (v.bitrate * 30).toLong() || now - stallHoldSince > 120_000) {
                stallHoldSince = 0L
                TorrentEngine.note("PLAYER", "Slow swarm: ${ahead / 1048576} MB ahead after the stall, playing on (P53)")
                player.play()
            }
            return
        }
        val stalled = player.playbackState == Player.STATE_BUFFERING && player.playWhenReady
        if (!stalled) { stallSince = 0L; return }
        if (stallSince == 0L) { stallSince = now; return }
        if (now - stallSince >= 3_000) {
            stallSince = 0L
            stallHoldSince = now
            TorrentEngine.note("PLAYER", "Slow swarm: stalled, holding until 30 s of video is on disk (P53)")
            player.pause()
        }
    }

    /** "Buffer first": pause until enough is on disk to play to the end without stopping. */
    fun slowBufferFirst() {
        val v = slowNotice ?: return
        slowChoice = SlowChoice.BUFFER
        slowNotice = null
        bufferingFirst = v
        TorrentEngine.note("PLAYER", "Slow swarm: buffering first, ${v.needAhead / 1048576} MB (P53)")
        player.pause()
    }

    /** "Play anyway": keep playing; stalls are held a little longer so they come less often. */
    fun slowPlayAnyway() {
        slowChoice = SlowChoice.ANYWAY
        slowNotice = null
        TorrentEngine.note("PLAYER", "Slow swarm: playing anyway (P53)")
    }

    /** Stop buffering first and play now (from the buffering card). */
    fun slowStopBuffering() {
        bufferingFirst = null
        slowChoice = SlowChoice.ANYWAY
        player.play()
    }

    // Last in the class on purpose: the lifecycle scope starts these loops immediately, so every
    // property they read must already be initialised (they once ran before creditsStartMs was).
    init {
        scope.launch {
            while (isActive) {
                lookUpCredits()
                checkCredits(positionNow())
                autoSkipIntro(player.currentPosition)
                probeState = Triple(player.currentPosition, player.duration.coerceAtLeast(0), player.isPlaying)
                probeSubs = player.currentTracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSelected }
                if (TestHooks.muted && player.volume != 0f) player.volume = 0f
                stream?.let { s ->
                    // An MKV started without its seek index: fetch it as soon as it's playing, so a
                    // subtitle file, casting or a seek soon after finds it there (waiting for 8 s
                    // of buffer first left it missing for half a minute on slow swarms).
                    if (s.indexHidden && player.isPlaying) withContext(Dispatchers.IO) { s.fetchIndex() }
                    // Part of what it read before its piece was checked turned out bad (maybe the
                    // index): load again from here so nothing wrong stays in the player.
                    if (s.takeBadRead()) {
                        val pos = player.currentPosition
                        TorrentEngine.note("PLAYER", "Reloading at ${pos / 1000}s: data read early failed its check")
                        if (s.indexHidden || s.playerMissingIndex) seekWithIndex(s, pos)
                        else {
                            player.setMediaSource(ExternalSubtitles.mediaSource(s, Uri.parse("torrent://stream/" + Uri.encode(s.fileName)), externalSubs, ass), pos)
                            player.prepare()
                        }
                    }
                    stats = withContext(Dispatchers.IO) { runCatching { s.stats() }.getOrNull() }
                    light = lightTracker.update(stats, durationNow().coerceAtLeast(0))
                    pieces = withContext(Dispatchers.IO) { runCatching { s.pieceMap(160) }.getOrDefault(BooleanArray(0)) }
                    runCatching { checkSlowSwarm(s) }
                }
                delay(1000)
            }
        }
        // P49 (verbose only): every 10 s of playing, how smoothly frames came out, so a stutter
        // log shows whether it's dropped or late frames, the audio, heat or the screen's rate.
        if (TorrentEngine.verbose) scope.launch {
            var last: IntArray? = null
            var lastLead = 0L to 0
            while (isActive) {
                delay(10_000)
                if (!isPlaying) { last = null; continue }
                runCatching { logSmoothness(last, lastLead) }.getOrNull()?.let { (now, lead) -> last = now; lastLead = lead }
            }
        }
        scope.launch {
            while (isActive) {
                delay(5000)
                if (isPlaying || (castSuspended && io.github.aeradawn.riptide.cast.CastManager.state.value is io.github.aeradawn.riptide.cast.CastManager.State.Casting)) saveProgress()
                prefetchNextIfNear()
            }
        }
    }

    /**
     * P49: one "PLAYER: smoothness" line for the last 10 s: frames shown, dropped (late past
     * ExoPlayer's limit) and skipped, the decoder's average lead (how early frames were ready;
     * near 0 or below means late), audio underruns, the phone's heat, the screen's and the video's
     * frame rates. Returns the counters to diff against next time.
     */
    private fun logSmoothness(prev: IntArray?, prevLead: Pair<Long, Int>): Pair<IntArray, Pair<Long, Int>>? {
        val c = player.videoDecoderCounters ?: return null
        c.ensureUpdated()
        val now = intArrayOf(c.renderedOutputBufferCount, c.droppedBufferCount, c.skippedOutputBufferCount)
        val lead = c.totalVideoFrameProcessingOffsetUs to c.videoFrameProcessingOffsetCount
        if (prev != null) {
            val shown = now[0] - prev[0]; val dropped = now[1] - prev[1]; val skipped = now[2] - prev[2]
            val n = lead.second - prevLead.second
            val leadMs = if (n > 0) "%.1f ms".format(java.util.Locale.US, (lead.first - prevLead.first) / 1000.0 / n) else "?"
            val heat = if (android.os.Build.VERSION.SDK_INT >= 29) {
                when ((activity.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager).currentThermalStatus) {
                    0 -> "none"; 1 -> "light"; 2 -> "moderate"; 3 -> "severe"; 4 -> "critical"; 5 -> "emergency"; 6 -> "shutdown"; else -> "?"
                }
            } else "?"
            @Suppress("DEPRECATION")
            val hz = runCatching { activity.windowManager.defaultDisplay.refreshRate }.getOrDefault(0f)
            val fps = player.videoFormat?.frameRate ?: -1f
            val u = underruns; underruns = 0
            TorrentEngine.debug("PLAYER", "smoothness 10s: shown=$shown dropped=$dropped skipped=$skipped lead=$leadMs underruns=$u " +
                "heat=$heat screen=${"%.0f".format(java.util.Locale.US, hz)}Hz video=${if (fps > 0) "%.3f".format(java.util.Locale.US, fps) else "?"}fps " +
                "@${player.currentPosition}ms")
        } else underruns = 0
        return now to lead
    }
}

/** With Verbose log on: what ExoPlayer is doing (states, loads, decoders, errors). */
@UnstableApi
private object VerbosePlayerLog : androidx.media3.exoplayer.analytics.AnalyticsListener {
    private fun d(msg: String) = TorrentEngine.debug("PLAYER", msg)
    private fun at(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime) = "@${t.currentPlaybackPositionMs}ms"
    override fun onPlaybackStateChanged(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, state: Int) =
        d("state ${when (state) { Player.STATE_IDLE -> "idle"; Player.STATE_BUFFERING -> "buffering"; Player.STATE_READY -> "ready"; else -> "ended" }} ${at(t)}")
    override fun onIsPlayingChanged(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, isPlaying: Boolean) = d("playing=$isPlaying ${at(t)}")
    override fun onIsLoadingChanged(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, isLoading: Boolean) = d("loading=$isLoading ${at(t)} buffered=${t.totalBufferedDurationMs}ms")
    override fun onLoadError(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, info: androidx.media3.exoplayer.source.LoadEventInfo, data: androidx.media3.exoplayer.source.MediaLoadData, error: java.io.IOException, wasCanceled: Boolean) =
        d("load error ${at(t)}: $error (canceled=$wasCanceled)" + traceOf(error))
    override fun onPlayerError(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, error: androidx.media3.common.PlaybackException) =
        d("player error ${at(t)}: ${error.errorCodeName} ${error.message} cause=${error.cause}" + traceOf(error))
    override fun onVideoDecoderInitialized(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) =
        d("video decoder $decoderName (${initializationDurationMs}ms)")
    override fun onAudioDecoderInitialized(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) =
        d("audio decoder $decoderName (${initializationDurationMs}ms)")
    override fun onVideoInputFormatChanged(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, format: androidx.media3.common.Format, decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?) =
        d("video format ${androidx.media3.common.Format.toLogString(format)}")
    override fun onAudioInputFormatChanged(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, format: androidx.media3.common.Format, decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?) =
        d("audio format ${androidx.media3.common.Format.toLogString(format)}")
    override fun onDroppedVideoFrames(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) = d("dropped $droppedFrames frames in ${elapsedMs}ms ${at(t)}")
    override fun onAudioUnderrun(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) = d("audio underrun ${at(t)}")
    override fun onPositionDiscontinuity(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) =
        d("jump ${oldPosition.positionMs}→${newPosition.positionMs}ms reason=$reason")

    /** Where an error came from: the innermost cause's first frames (the log had only its name). */
    private fun traceOf(e: Throwable?): String {
        var c = e ?: return ""
        while (c.cause != null && c.cause !== c) c = c.cause!!
        val frames = c.stackTrace.take(12).joinToString("\n    at ") { it.toString() }
        return if (frames.isEmpty()) "" else "\n  innermost: $c\n    at $frames"
    }
}
