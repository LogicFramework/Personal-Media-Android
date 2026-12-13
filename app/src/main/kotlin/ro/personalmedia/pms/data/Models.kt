package ro.personalmedia.pms.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** `GET /api/v1/server`. [mobile] is the contract-revision-2 capability marker (PROVISIONAL name, see docs/CLIENT-CONTRACT-V2.md). */
@Serializable
data class ServerInfo(
    val product: String = "",
    val api: Int = 0,
    val name: String? = null,
    @SerialName("mobile_contract") val mobile: MobileMarker? = null,
)

@Serializable data class Account(val id: Long = 0, val username: String = "", val role: String = "member", val email: String? = null)

@Serializable data class Device(val id: Long = 0, val name: String = "", val platform: String = "", val scope: String = "full")

/** The one personal identity of an account on one server: no profile list, no selection, no PIN. */
@Serializable
data class Identity(
    @SerialName("display_name") val displayName: String = "",
    val avatar: String = "fox",
    val locale: String = "en",
    @SerialName("preferred_audio_lang") val preferredAudioLang: String? = null,
    @SerialName("preferred_subtitle_lang") val preferredSubtitleLang: String? = null,
    @SerialName("subtitle_mode") val subtitleMode: String = "off",
    @SerialName("view_mode") val viewMode: String = "grid",
    @SerialName("autoplay_next") val autoplayNext: Boolean = true,
)

/** Playback limits that apply to this account on this server (PROVISIONAL shape). */
@Serializable
data class Permissions(
    @SerialName("max_streams") val maxStreams: Int? = null,
    @SerialName("max_height") val maxHeight: Int? = null,
    @SerialName("allow_transcode") val allowTranscode: Boolean = true,
    @SerialName("allow_download") val allowDownload: Boolean = false,
    @SerialName("all_libraries") val allLibraries: Boolean = true,
)

@Serializable data class Me(val account: Account? = null, val identity: Identity? = null, val device: Device? = null, val permissions: Permissions? = null)

@Serializable data class Meta(val page: Int = 1, @SerialName("per_page") val perPage: Int = 50, val total: Int = 0)

@Serializable data class Page<T>(val data: List<T> = emptyList(), val meta: Meta = Meta())

@Serializable
data class PairStart(
    @SerialName("device_code") val deviceCode: String,
    @SerialName("user_code") val userCode: String,
    @SerialName("verification_url") val verificationUrl: String,
    @SerialName("expires_in") val expiresIn: Int = 600,
    val interval: Int = 5,
)

@Serializable
data class Card(
    val id: Long,
    val kind: String = "movie",
    val name: String = "",
    val year: Int? = null,
    val poster: String? = null,
    val state: String = "unwatched",
    val percent: Int? = null,
    @SerialName("position_ms") val positionMs: Long = 0,
    @SerialName("duration_ms") val durationMs: Long? = null,
    @SerialName("remaining_episodes") val remainingEpisodes: Int? = null,
    val resolution: String? = null,
    @SerialName("media_file_id") val mediaFileId: Long? = null,
    @SerialName("season_number") val seasonNumber: Int? = null,
    @SerialName("episode_number") val episodeNumber: Int? = null,
    @SerialName("show_id") val showId: Long? = null,
)

@Serializable
data class Featured(
    val title: Card,
    @SerialName("media_file_id") val mediaFileId: Long? = null,
    val backdrop: String? = null,
    val overview: String? = null,
)

@Serializable
data class Home(
    val featured: Featured? = null,
    @SerialName("continue") val continueWatching: List<Card> = emptyList(),
    val recent: List<Card> = emptyList(),
)

@Serializable data class Library(val id: Long, val name: String, val kind: String = "mixed", val enabled: Boolean = true)

@Serializable data class Genre(val id: Long = 0, val name: String = "")

@Serializable data class CastMember(val name: String = "", val character: String? = null)

@Serializable data class ShowRef(val id: Long = 0, val name: String = "", val year: Int? = null)

@Serializable
data class OwnState(
    val state: String = "unwatched",
    val episodes: Int? = null,
    val watched: Int? = null,
    val partial: Int? = null,
    @SerialName("position_ms") val positionMs: Long = 0,
    @SerialName("duration_ms") val durationMs: Long? = null,
    @SerialName("media_file_id") val mediaFileId: Long? = null,
)

@Serializable
data class VideoInfo(val codec: String = "", val width: Int? = null, val height: Int? = null, @SerialName("hdr_format") val hdrFormat: String? = null)

@Serializable
data class AudioInfo(
    val index: Int,
    val codec: String = "",
    val channels: Int? = null,
    val language: String? = null,
    val label: String? = null,
    val default: Boolean = false,
)

@Serializable
data class SubtitleInfo(
    val id: Long,
    val language: String? = null,
    val forced: Boolean = false,
    val sdh: Boolean = false,
    val format: String = "",
)

@Serializable
data class MediaFile(
    val id: Long,
    val name: String = "",
    val status: String = "present",
    @SerialName("duration_ms") val durationMs: Long? = null,
    val part: Int = 1,
    val version: String? = null,
    val video: VideoInfo? = null,
    val audio: List<AudioInfo> = emptyList(),
    val subtitles: List<SubtitleInfo> = emptyList(),
)

@Serializable
data class UpNext(
    val title: TitleRef? = null,
    @SerialName("media_file_id") val mediaFileId: Long? = null,
    @SerialName("position_ms") val positionMs: Long = 0,
    val kind: String = "start",
)

/** One shape for movie, show, season and episode details; fields not in a kind stay at their defaults. */
@Serializable
data class TitleDetails(
    val id: Long,
    val kind: String,
    val name: String = "",
    @SerialName("original_name") val originalName: String? = null,
    val year: Int? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    val overview: String? = null,
    val rating: Double? = null,
    @SerialName("content_rating") val contentRating: String? = null,
    @SerialName("duration_ms") val durationMs: Long? = null,
    val resolution: String? = null,
    val poster: String? = null,
    val backdrop: String? = null,
    val still: String? = null,
    val genres: List<Genre> = emptyList(),
    val cast: List<CastMember> = emptyList(),
    val directors: List<String> = emptyList(),
    val enabled: Boolean = true,
    val state: OwnState = OwnState(),
    val favorite: Boolean = false,
    val watchlist: Boolean = false,
    val files: List<MediaFile> = emptyList(),
    @SerialName("up_next") val upNext: UpNext? = null,
    @SerialName("season_number") val seasonNumber: Int? = null,
    @SerialName("episode_number") val episodeNumber: Int? = null,
    val show: ShowRef? = null,
)

/** Child of a show (season) or of a season (episode). */
@Serializable
data class Child(
    val id: Long,
    val kind: String,
    val name: String = "",
    @SerialName("season_number") val seasonNumber: Int? = null,
    @SerialName("episode_number") val episodeNumber: Int? = null,
    val overview: String? = null,
    @SerialName("duration_ms") val durationMs: Long? = null,
    val still: String? = null,
    val state: String = "unwatched",
    val episodes: Int? = null,
    val watched: Int? = null,
    val partial: Int? = null,
    @SerialName("position_ms") val positionMs: Long = 0,
    @SerialName("media_file_id") val mediaFileId: Long? = null,
)

@Serializable
data class TitleRef(
    val id: Long = 0,
    val kind: String = "movie",
    val name: String = "",
    val year: Int? = null,
    @SerialName("season_number") val seasonNumber: Int? = null,
    @SerialName("episode_number") val episodeNumber: Int? = null,
    val show: ShowRef? = null,
)

@Serializable
data class FileState(
    @SerialName("title_id") val titleId: Long = 0,
    val state: String = "unwatched",
    @SerialName("position_ms") val positionMs: Long = 0,
    @SerialName("duration_ms") val durationMs: Long? = null,
    @SerialName("media_file_id") val mediaFileId: Long? = null,
)

@Serializable
data class NextEpisode(
    val title: TitleRef,
    @SerialName("media_file_id") val mediaFileId: Long? = null,
    @SerialName("position_ms") val positionMs: Long = 0,
    @SerialName("duration_ms") val durationMs: Long? = null,
)

@Serializable data class NextResponse(val data: NextEpisode? = null, val autoplay: Boolean = false)

@Serializable
data class Person(val name: String = "", val titles: List<TitleRef> = emptyList())

@Serializable
data class SearchResults(
    val movies: List<Card> = emptyList(),
    val shows: List<Card> = emptyList(),
    val episodes: List<TitleRef> = emptyList(),
    val people: List<Person> = emptyList(),
)

@Serializable
data class Problem(val title: String = "", val status: Int = 0, val code: String = "", val detail: String = "")

// ---- Playback ----

@Serializable
data class Capabilities(
    val containers: List<String>,
    val video: List<String>,
    val audio: List<String>,
    @SerialName("max_height") val maxHeight: Int?,
    @SerialName("max_audio_channels") val maxAudioChannels: Int,
    val hdr: Boolean,
    @SerialName("audio_track_switching") val audioTrackSwitching: Boolean,
    @SerialName("native_hls") val nativeHls: Boolean,
)

@Serializable
data class PlaybackRequest(
    @SerialName("media_file_id") val mediaFileId: Long,
    val target: String = "browser",
    @SerialName("start_ms") val startMs: Long = 0,
    @SerialName("audio_stream_index") val audioStreamIndex: Int? = null,
    @SerialName("subtitle_id") val subtitleId: Long? = null,
    val capabilities: Capabilities,
)

@Serializable
data class AudioTrack(
    val index: Int,
    val codec: String = "",
    val channels: Int? = null,
    val language: String? = null,
    val label: String? = null,
    val default: Boolean = false,
    val selected: Boolean = false,
)

@Serializable
data class SubtitleTrack(
    val id: Long,
    val language: String? = null,
    val forced: Boolean = false,
    val sdh: Boolean = false,
    val format: String = "",
    val url: String? = null,
    @SerialName("burn_in") val burnIn: Boolean = false,
    val selected: Boolean = false,
)

@Serializable
data class PlaybackSession(
    val id: String,
    val mode: String,
    val reasons: List<String> = emptyList(),
    val url: String,
    @SerialName("content_type") val contentType: String = "",
    @SerialName("start_offset_ms") val startOffsetMs: Long = 0,
    @SerialName("duration_ms") val durationMs: Long? = null,
    @SerialName("audio_tracks") val audioTracks: List<AudioTrack> = emptyList(),
    val subtitles: List<SubtitleTrack> = emptyList(),
    @SerialName("expires_at") val expiresAt: String = "",
)

@Serializable
data class PlaybackStatus(
    val id: String = "",
    val mode: String = "direct",
    val status: String = "ready",
    @SerialName("start_offset_ms") val startOffsetMs: Long = 0,
    @SerialName("actual_offset_ms") val actualOffsetMs: Long? = null,
    val error: String? = null,
)
