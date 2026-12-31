package com.jing.sakura.player

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import com.jing.sakura.repo.EnglishProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.UriUtil
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.hls.HlsDataSourceFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.upstream.ParsingLoadable.Parser
import com.jing.sakura.TvOptions
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Cache clear source bytes below MacSource, never processed frames, keys or manifests. */
@UnstableApi
internal fun episodeMediaSource(
    client: OkHttpClient, url: String, headers: Map<String, String>,
    control: PreviewHandoffLoadControl, englishCaptions: String? = null,
    subtitleTracks: List<ExternalSubtitleTrack> = emptyList(),
    englishStream: Boolean = false, directRetry: Boolean = false,
    enabled: () -> Boolean = { true }
): MediaSource {
    fun allowAhead() = control.playingFullEpisode && enabled() && !TvOptions.constrained && hasPlaybackHeadroom()
    fun http(transport: OkHttpClient) = OkHttpDataSource.Factory(transport).setDefaultRequestProperties(headers)
    if (englishStream || englishCaptions != null) {
        // Keep third-party English streams isolated on EnglishProvider.client with only their stream headers.
        val externalTracks = when {
            subtitleTracks.isNotEmpty() -> subtitleTracks
            else -> englishCaptions?.takeUnless { it == EnglishStream.EMBEDDED_CAPTIONS }?.let {
                listOf(ExternalSubtitleTrack(it, "en", "English", isDefault = true))
            }.orEmpty()
        }
        val captions = externalTracks.mapIndexed { idx, track ->
            MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(track.url))
                .setId("ext:$idx:${track.language}")
                .setLanguage(track.language)
                .setLabel(track.label)
                .setMimeType(MimeTypes.TEXT_VTT)
                .setRoleFlags(C.ROLE_FLAG_SUBTITLE)
                .setSelectionFlags(if (track.isDefault) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }
        val englishItem = MediaItem.Builder().setUri(url).setMimeType(MimeTypes.APPLICATION_M3U8)
            .setSubtitleConfigurations(captions).build()
        val captionUrls = externalTracks.mapNotNull { it.url.toHttpUrlOrNull() }.toSet()
        val transport = if (captionUrls.isEmpty()) EnglishProvider.client else EnglishProvider.client.newBuilder()
            .addInterceptor { chain ->
                val request = chain.request()
                val response = chain.proceed(request)
                if (request.url in captionUrls && response.isSuccessful &&
                    (response.code != 206 || response.header("Content-Range")?.startsWith("bytes 0-") == true)) {
                    val valid = try {
                        EnglishProvider.hasWebVttCues(response.peekBody(16 * 1024L).string())
                    } catch (e: java.io.IOException) {
                        response.close()
                        throw e
                    }
                    if (!valid) {
                        response.close()
                        throw java.io.IOException("Invalid subtitle file")
                    }
                }
                response
            }.build()
        return DefaultMediaSourceFactory(http(transport))
            // Allow one transient retry before moving to alternate servers.
            .setLoadErrorHandlingPolicy(androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy(1))
            .createMediaSource(englishItem)
    }
    val item = MediaItem.fromUri(url)
    if (directRetry) {
        val directFactory = http(client)
        val errorPolicy = androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy(1)
        return if (url.contains("m3u8", true)) {
            HlsMediaSource.Factory(directFactory)
                .setLoadErrorHandlingPolicy(errorPolicy)
                .createMediaSource(item)
        } else {
            DefaultMediaSourceFactory(directFactory)
                .setLoadErrorHandlingPolicy(errorPolicy)
                .createMediaSource(item)
        }
    }
    val lookahead = if (url.contains("m3u8", true))
        HlsLookahead(client) { allowAhead() && control.bufferedMs < 12_000 } else null
    val preload = EpisodePreload(client, headers, control.cacheNamespace, lookahead,
        { control.playingFullEpisode && enabled() }, { control.canPrefetch && allowAhead() })
    val interceptor = lookahead ?: ParallelMp4(client, { preload.mp4 = it }) { speed ->
        parallelism(speed, control.bufferedMs, allowAhead())
    }
    val media = http(client.newBuilder().addInterceptor(interceptor).build())
    val cached = DataSource.Factory { EpisodeReader(media, preload) }
    val source = if (lookahead == null) DefaultMediaSourceFactory(cached).createMediaSource(item)
    else {
        val other = http(client)
        HlsMediaSource.Factory(HlsDataSourceFactory { type ->
            (if (type == C.DATA_TYPE_MEDIA) cached else other).createDataSource()
        }).setPlaylistParserFactory(lookahead).createMediaSource(item)
    }
    return object : WrappingMediaSource(source) {
        override fun releaseSourceInternal() {
            preload.cancel()
            lookahead?.clear()
            super.releaseSourceInternal()
        }
    }
}

/** Observe Media3's selected VOD playlist. Never guess segment numbers or prefetch keys. */
@UnstableApi
internal class HlsLookahead(
    private val client: OkHttpClient, private val allowed: () -> Boolean
) : HlsPlaylistParserFactory, Interceptor {
    private data class Part(val url: HttpUrl, val range: String?)
    private val parsers = DefaultHlsPlaylistParserFactory()
    private var following = emptyMap<Part, Part>()
    private var eligible = emptySet<Part>()

    private fun part(spec: DataSpec): Part? {
        val url = spec.uri.toString().toHttpUrlOrNull() ?: return null
        return Part(url, if (spec.length < 0) null else "bytes=${spec.position}-${spec.position + spec.length - 1}")
    }

    @Synchronized fun contains(spec: DataSpec): Boolean {
        val candidate = part(spec) ?: return false
        // A resumed request may cover only the tail of a previously indexed whole segment.
        return candidate in eligible || candidate.copy(range = null) in eligible
    }

    @Synchronized fun next(spec: DataSpec): DataSpec? {
        val next = following[part(spec)] ?: return null
        return DataSpec.Builder().setUri(next.url.toString()).apply {
            next.range?.removePrefix("bytes=")?.let {
                val start = it.substringBefore('-').toLong()
                setPosition(start)
                setLength(it.substringAfter('-').toLong() - start + 1)
            }
        }.build()
    }
    private var pending: Pair<Request, MediaReadAhead>? = null
    private var started = false

    override fun createPlaylistParser() = observe(parsers.createPlaylistParser())
    override fun createPlaylistParser(master: HlsMultivariantPlaylist, previous: HlsMediaPlaylist?) =
        observe(parsers.createPlaylistParser(master, previous))

    private fun observe(parser: Parser<HlsPlaylist>) = Parser { uri, stream ->
        parser.parse(uri, stream).also { if (it is HlsMediaPlaylist) index(it) }
    }

    @Synchronized private fun index(list: HlsMediaPlaylist) {
        clear()
        if (!list.hasEndTag || list.protectionSchemes != null || list.segments.size > 5000 ||
            TvOptions.constrained || !hasPlaybackHeadroom()) return
        val pairs = HashMap<Part, Part>()
        var previous: Part? = null
        for (segment in list.segments) {
            val url = UriUtil.resolve(list.baseUri, segment.url).toHttpUrlOrNull()
            val length = segment.byteRangeLength
            val offset = segment.byteRangeOffset
            val part = when {
                url == null || segment.hasGapTag || segment.fullSegmentEncryptionKeyUri != null ||
                    segment.drmInitData != null -> null
                length == C.LENGTH_UNSET.toLong() -> Part(url, null)
                length in 1..LIMIT && offset in 0..Long.MAX_VALUE - length ->
                    Part(url, "bytes=$offset-${offset + length - 1}")
                else -> null
            }
            if (previous != null && part != null && previous != part &&
                previous.url.scheme == part.url.scheme && previous.url.host == part.url.host &&
                previous.url.port == part.url.port) pairs[previous] = part
            previous = part
        }
        following = pairs
        eligible = pairs.keys + pairs.values
    }

    @Synchronized fun clear() {
        pending?.second?.cancel()
        pending = null
        following = emptyMap()
        eligible = emptySet()
        started = false
    }

    @Synchronized private fun take(request: Request): MediaReadAhead? {
        val old = pending
        pending = null
        val hit = old?.takeIf { it.first.url == request.url && it.first.headers == request.headers }?.second
        if (hit == null) old?.second?.cancel()
        return hit
    }

    @Synchronized private fun schedule(request: Request) {
        val next = following[Part(request.url, request.header("Range"))]
        // Leave all bandwidth to the first segment until the initial picture can be decoded.
        if (next != null && !started) {
            started = true
            return
        }
        if (pending == null && next != null && allowed()) {
            val target = request.newBuilder().url(next.url).removeHeader("Range").apply {
                next.range?.let { header("Range", it) }
            }.build()
            MediaReadAhead.start(client, target, LIMIT) { response ->
                response.identityEncoding() && response.request.url == next.url &&
                    if (next.range == null) response.code == 200
                    else response.code == 206 &&
                        response.header("Content-Range")?.substringBefore('/') == next.range.replace("=", " ")
            }?.let { pending = target to it }
        }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.method != "GET") return chain.proceed(request)
        // Give the demanded segment first access to the connection, even on a cold start.
        // A cache hit is consumed immediately. Start a new pair only alongside
        // a real foreground fetch so we don't race a just-scheduled download.
        take(request)?.take(500)?.let { return it }
        val response = chain.proceed(request)
        if (response.isSuccessful && response.request.url == request.url &&
            (response.body?.contentLength() ?: 0L) <= LIMIT) schedule(request)
        return response
    }

    private companion object { const val LIMIT = 4L * 1024 * 1024 }
}
