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

    init {
        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onVideoDecoderInitialized(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) { videoDecoder = decoderName }
            override fun onAudioDecoderInitialized(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) { audioDecoder = decoderName }
            override fun onDroppedVideoFrames(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) { this@PlayerController.droppedFrames += droppedFrames }
        })
        if (TorrentEngine.verbose) player.addAnalyticsListener(VerbosePlayerLog)
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                playbackState = state
                if (state == Player.STATE_ENDED) saveProgress()
            }

            override fun onPlayerError(e: PlaybackException) {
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

            override fun onTracksChanged(tracks: Tracks) {
                tracksVersion++
                checkSubtitles(tracks)
                autoFindSubtitles(tracks)
            }
        })
    }

    fun open(s: TorrentStream, hash: String, index: Int, forCast: Boolean = false) {
        stream = s
        TestHooks.player = probe
        subtitlesChecked = false
        autoChecked = false
        onlineHits = null
        subtitleStatus = null
        error = null
        stats = null
        pieces = BooleanArray(0)
        title = s.fileName
        subtitle = null
        openedHash = hash
        openedIndex = index
        externalSubs = ExternalSubtitles.saved(activity, hash, index)
        firstCueLogged = false
        prefetchedNext = false
        creditsStartMs = null
        creditsReached = false
        creditsLooked = false
        knownDurationMs = 0
        cancelCastUpNext()
        applyPreferences()
        scope.launch {
            // Look up where you left off first, and start the player there. (Starting at 0 and
            // jumping later downloaded and decoded the opening for nothing, and needed a seek.)
            val v = withContext(Dispatchers.IO) { Library.dao.video(hash, index) }
            val m = v?.let { withContext(Dispatchers.IO) { Library.dao.mediaNow(it.mediaId) } }
            val resume = v?.takeIf { it.positionMs > 10_000 && !it.watched && Settings.current.resumeMode != "NEVER" }?.positionMs
            if (stream !== s) return@launch // another video was opened meanwhile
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
        if (creditsLooked) return
        val dur = durationNow().takeIf { it > 0 } ?: return
        val v = video ?: return
        creditsLooked = true
        val m = media
        scope.launch { creditsStartMs = runCatching { Credits.startMs(m, v, dur) }.getOrNull() }
    }

    /** Called every second: notices the credits starting (on the phone, or the TV's [positionMs]). */
    fun checkCredits(positionMs: Long) {
        val start = creditsStartMs ?: return
        if (creditsReached || positionMs < start) return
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
    private var openedHash = ""
    private var openedIndex = 0
    private var firstCueLogged = false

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

    private fun addSubtitles(subs: List<ExternalSub>) {
        val s = stream ?: return
        val merged = (externalSubs + subs).distinctBy { it.path }
        if (merged.size == externalSubs.size) {
            // Already attached: just switch to it.
            selectExternal(ExternalSubtitles.TAG + subs.first().label); return
        }
        externalSubs = merged
        ExternalSubtitles.save(activity, openedHash, openedIndex, merged)
        selectAfterReload = ExternalSubtitles.TAG + subs.first().label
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
            language = SubtitleSearch.preferredLanguage(),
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
        if (!p.subtitlesOn || !p.autoSubtitles || externalSubs.isNotEmpty()) return
        val lang = SubtitleSearch.preferredLanguage()
        val hasFull = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.any { g ->
            (0 until g.length).any { i -> val f = g.getTrackFormat(i); g.isTrackSupported(i) && !isForced(f) && (f.language == null || f.language == "und" || SubtitleSearch.sameLanguage(f.language, lang)) }
        }
        if (hasFull) return
        val key = "auto-tried:$openedHash:$openedIndex"
        val prefs = activity.getSharedPreferences("external_subs", Context.MODE_PRIVATE)
        if (prefs.getBoolean(key, false)) return
        prefs.edit().putBoolean(key, true).apply()
        val s = stream ?: return
        scope.launch {
            subtitleStatus = "Finding subtitles…"
            TorrentEngine.note("PLAYER", "No full subtitles in your language in this video; looking for some")
            if (ExternalSubtitles.inTorrent(s).isNotEmpty()) {
                val fromTorrent = runCatching { ExternalSubtitles.fetchFromTorrent(s) { msg -> scope.launch { subtitleStatus = msg } } }.getOrElse { emptyList() }
                val pick = fromTorrent.firstOrNull { SubtitleSearch.sameLanguage(it.language, lang) } ?: fromTorrent.firstOrNull { it.language == null }
                if (pick != null) { subtitleStatus = null; addSubtitles(pick); return@launch }
            }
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

    private fun isForced(f: Format) = f.selectionFlags and C.SELECTION_FLAG_FORCED != 0 || f.label?.contains("forced", true) == true
    private var subtitlesChecked = false

    /**
     * Once per video: log the subtitle tracks, and if the player picked a "forced" track (which
     * only shows the odd foreign-language line, so looks like no subtitles at all) while a full
     * track exists, switch to the full one. A default flag on the forced track otherwise wins.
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
            listOfNotNull(f.label, f.language, f.sampleMimeType?.substringAfter('/'), "forced".takeIf { forced(f) },
                "default".takeIf { f.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0 },
                "unsupported".takeIf { !g.isTrackSupported(i) }, "SELECTED".takeIf { g.isTrackSelected(i) }).joinToString(" ")
        } + if (subtitlesDisabled) " (subtitles switched off)" else "")
        if (subtitlesDisabled || !Settings.current.subtitlesOn) return
        val picked = all.firstOrNull { (g, i, _) -> g.isTrackSelected(i) }
        if (picked != null && !forced(picked.third)) return
        val lang = picked?.third?.language
        val full = all.filter { (g, i, f) -> g.isTrackSupported(i) && !forced(f) }
        val best = full.firstOrNull { it.third.language == lang && lang != null }
            ?: full.firstOrNull { it.third.language?.let { l -> Locale(l).language == Locale(Settings.current.subtitleLanguage.trim().ifBlank { Locale.getDefault().language }).language } == true }
            ?: full.firstOrNull().takeIf { picked != null }
            ?: return
        TorrentEngine.note("PLAYER", "Showing full subtitles (${best.third.label ?: best.third.language}) instead of " + (picked?.let { "the forced track" } ?: "none"))
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(best.first.mediaTrackGroup, best.second))
            .build()
    }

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
        val b = player.trackSelectionParameters.buildUpon()
        if (p.audioLanguage.isNotBlank()) b.setPreferredAudioLanguage(p.audioLanguage.trim())
        // Forced tracks only show foreign-language lines; prefer full subtitles when they're on.
        b.setIgnoredTextSelectionFlags(C.SELECTION_FLAG_FORCED)
        if (p.subtitlesOn) {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            b.setPreferredTextLanguage(p.subtitleLanguage.trim().ifBlank { Locale.getDefault().language })
            b.setSelectUndeterminedTextLanguage(true)
        } else if (p.subtitleLanguage.isNotBlank()) {
            b.setPreferredTextLanguage(p.subtitleLanguage.trim())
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

    fun saveProgress() {
        val v = video ?: return
        // While casting the phone's player is stopped: the TV's position is the real one.
        val pos = positionNow()
        val dur = durationNow()
        if (dur <= 0) return
        val credits = creditsStartMs
        ioScope.launch { runCatching { Library.saveProgress(v, pos, dur, credits) } }
    }

    private var castSuspended = false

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

    fun changeSpeed(value: Float) {
        player.setPlaybackSpeed(value)
        speed = value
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
    }

    fun subtitlesOff() {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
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

    // Last in the class on purpose: the lifecycle scope starts these loops immediately, so every
    // property they read must already be initialised (they once ran before creditsStartMs was).
    init {
        scope.launch {
            while (isActive) {
                lookUpCredits()
                checkCredits(positionNow())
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
                    pieces = withContext(Dispatchers.IO) { runCatching { s.pieceMap(160) }.getOrDefault(BooleanArray(0)) }
                }
                delay(1000)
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
