package ro.personalmedia.pms.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ro.personalmedia.pms.AppViewModel
import ro.personalmedia.pms.Loadable
import ro.personalmedia.pms.R
import ro.personalmedia.pms.Route
import ro.personalmedia.pms.data.ApiException
import ro.personalmedia.pms.data.Child
import ro.personalmedia.pms.data.newestFirst
import ro.personalmedia.pms.data.MediaFile
import ro.personalmedia.pms.data.TitleDetails

private data class Seasons(val seasons: List<Child>, val episodes: Map<Long, List<Child>>)

private fun runtimeText(ms: Long?): String? = ms?.takeIf { it > 0 }?.let { val m = it / 60000; if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min" }

@Composable
fun DetailsScreen(vm: AppViewModel, route: Route.Details, tv: Boolean) {
    val stack by vm.stack.collectAsState()
    val isTop = stack.lastOrNull() == route
    var details by remember { mutableStateOf<Loadable<TitleDetails>>(Loadable.Loading) }
    var seasons by remember { mutableStateOf<Seasons?>(null) }
    var seasonId by rememberSaveable { mutableStateOf<Long?>(null) }
    var attempt by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(route.id, attempt, isTop) {
        if (!isTop) return@LaunchedEffect
        vm.call { it.title(route.id) }
            .onSuccess { details = Loadable.Ready(it) }
            .onFailure { if (details !is Loadable.Ready) details = Loadable.Failed(it as ApiException) }
        if (route.kind == "show") {
            vm.call { it.children(route.id) }.onSuccess { page ->
                val list = page.data
                val sid = seasonId?.takeIf { s -> list.any { it.id == s } } ?: (list.firstOrNull { it.state != "watched" } ?: list.firstOrNull())?.id
                seasonId = sid
                val eps = seasons?.episodes?.toMutableMap() ?: mutableMapOf()
                list.forEach { s -> if (s.id == sid || eps.containsKey(s.id)) vm.call { it.children(s.id) }.onSuccess { eps[s.id] = it.data } }
                seasons = Seasons(list, eps)
            }
        }
    }
    // Episodes of a season load when the season is chosen.
    LaunchedEffect(seasonId) {
        val sid = seasonId ?: return@LaunchedEffect
        val cur = seasons ?: return@LaunchedEffect
        if (!cur.episodes.containsKey(sid)) vm.call { it.children(sid) }.onSuccess { seasons = cur.copy(episodes = cur.episodes + (sid to it.data)) }
    }

    when (val d = details) {
        Loadable.Loading -> LoadingView()
        is Loadable.Failed -> MessageView(stringResource(R.string.offline_title), errorText(d.error), action = stringResource(R.string.retry), onAction = { details = Loadable.Loading; attempt++ }, secondary = stringResource(R.string.back), onSecondary = { vm.back() })
        is Loadable.Ready -> DetailsBody(vm, d.value, seasons, seasonId, { seasonId = it }, tv, onToggleWatched = {
            scope.launch { vm.call { api -> api.setWatched(d.value.id, d.value.state.state != "watched") }; attempt++ }
        })
    }
}

private fun playRoute(file: MediaFile?, fileId: Long?, titleId: Long, name: String, startMs: Long, episode: Boolean): Route.Player? {
    val id = fileId ?: file?.id ?: return null
    return Route.Player(id, titleId, name, startMs, episode)
}

@Composable
private fun DetailsBody(
    vm: AppViewModel, d: TitleDetails, seasons: Seasons?, seasonId: Long?, onSeason: (Long) -> Unit, tv: Boolean, onToggleWatched: () -> Unit,
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(d.id) { if (tv) runCatching { first.requestFocus() } }
    val pad = if (tv) 48.dp else 16.dp
    var fileIndex by rememberSaveable { mutableStateOf(0) }
    val playable = d.files.filter { it.status == "present" }
    val file = playable.getOrNull(fileIndex.coerceIn(0, (playable.size - 1).coerceAtLeast(0)))
    val isShow = d.kind == "show"
    val displayName = if (d.kind == "episode") (d.show?.name?.let { "$it — " } ?: "") + d.name else d.name

    // What the main button does.
    val st = d.state
    val partial = st.state == "partial" && st.positionMs > 0
    val up = d.upNext
    val primaryRoute: Route.Player? = when {
        isShow -> up?.takeIf { it.mediaFileId != null && it.title != null }?.let {
            Route.Player(it.mediaFileId!!, it.title!!.id, (d.name + " · " + (it.title.name.ifBlank { "" })).trim(' ', '·'), if (it.kind == "resume") it.positionMs else 0, true)
        }
        else -> playRoute(file, st.mediaFileId?.takeIf { id -> playable.any { it.id == id } } ?: file?.id, d.id, displayName, if (partial) st.positionMs else 0, d.kind == "episode")
    }
    val primaryResume = if (isShow) up?.kind == "resume" else partial

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item(key = "head") {
            Box(Modifier.fillMaxWidth().height(if (tv) 420.dp else 300.dp)) {
                Picture(vm.img(d.backdrop ?: d.still ?: d.poster), d.name, Modifier.fillMaxSize(), ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(Pms.ScrimBrush))
                Row(Modifier.align(Alignment.BottomStart).padding(horizontal = pad, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.Bottom) {
                    if (tv || d.kind != "episode") Picture(vm.img(d.poster), d.name, Modifier.width(if (tv) 200.dp else 100.dp).height(if (tv) 300.dp else 150.dp).clipRounded(10.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(displayName, style = MaterialTheme.typography.displayLarge, color = Pms.TextHi, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        val meta = listOfNotNull(
                            d.year?.toString(), d.contentRating, runtimeText(d.durationMs ?: d.files.firstOrNull()?.durationMs),
                            d.files.firstOrNull()?.video?.height?.let { "${it}p" }, d.rating?.let { "★ %.1f".format(it) },
                            d.genres.take(3).joinToString(", ") { it.name }.ifEmpty { null },
                        ).joinToString("  ·  ")
                        if (meta.isNotEmpty()) Text(meta, color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            when (st.state) { "watched" -> stringResource(R.string.state_watched); "partial" -> stringResource(R.string.state_partial); else -> stringResource(R.string.state_unwatched) },
                            color = if (st.state == "watched") Pms.Ok else Pms.TextLow, style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
        item(key = "actions") {
            Column(Modifier.padding(horizontal = pad), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!d.enabled) Text(stringResource(R.string.details_disabled), color = Pms.AccentHi, style = MaterialTheme.typography.bodyMedium)
                else if (primaryRoute == null && !isShow) Text(stringResource(R.string.details_no_file), color = Pms.AccentHi, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (primaryRoute != null && d.enabled) {
                            item {
                                val label = when {
                                    isShow && up != null -> {
                                        val n = up.title?.let { t -> if (t.seasonNumber != null && t.episodeNumber != null) "S%02dE%02d".format(t.seasonNumber, t.episodeNumber) else t.name } ?: ""
                                        if (primaryResume) stringResource(R.string.details_resume, formatTime(primaryRoute.startMs)) + " · " + n else stringResource(R.string.details_next_episode, n)
                                    }
                                    primaryResume -> stringResource(R.string.details_resume, formatTime(primaryRoute.startMs))
                                    else -> stringResource(R.string.details_play)
                                }
                                PmsButton(label, { vm.openPlayer(primaryRoute) }, focusRequester = first, height = if (tv) 56.dp else 48.dp)
                            }
                            if (primaryResume && !isShow) item { PmsButton(stringResource(R.string.details_from_start), { vm.openPlayer(primaryRoute.copy(startMs = 0)) }, primary = false, height = if (tv) 56.dp else 48.dp) }
                        }
                        item {
                            PmsButton(
                                stringResource(if (st.state == "watched") R.string.details_mark_unwatched else R.string.details_mark_watched), onToggleWatched, primary = false,
                                focusRequester = if (primaryRoute == null || !d.enabled) first else null, height = if (tv) 56.dp else 48.dp,
                            )
                        }
                    }
                }
                if (playable.size > 1) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { Text(stringResource(R.string.details_versions), color = Pms.TextLow, modifier = Modifier.padding(end = 4.dp, top = 8.dp), style = MaterialTheme.typography.labelMedium) }
                        items(playable.size) { i ->
                            val f = playable[i]
                            Chip(listOfNotNull(f.version, f.video?.height?.let { "${it}p" }, f.part.takeIf { playable.any { p -> p.part != 1 } }?.let { "cd$it" }).joinToString(" · ").ifEmpty { "#${i + 1}" }, i == fileIndex, { fileIndex = i })
                        }
                    }
                }
            }
        }
        if (!d.overview.isNullOrBlank()) item(key = "overview") {
            Text(d.overview, Modifier.padding(horizontal = pad).fillMaxWidth(if (tv) 0.7f else 1f), color = Pms.TextMid, style = MaterialTheme.typography.bodyLarge)
        }
        if (isShow && seasons != null) {
            item(key = "seasons") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionTitle(stringResource(R.string.details_seasons), Modifier.padding(horizontal = pad))
                    LazyRow(contentPadding = PaddingValues(horizontal = pad), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(seasons.seasons, key = { it.id }) { s ->
                            Chip(if (s.seasonNumber == 0) stringResource(R.string.details_specials) else stringResource(R.string.details_season, s.seasonNumber ?: 0), s.id == seasonId, { onSeason(s.id) })
                        }
                    }
                }
            }
            // Newest first: the last episode on top, episode 1 at the bottom. The API lists them first to last.
            val eps = seasons.episodes[seasonId].orEmpty().newestFirst()
            items(eps, key = { "ep${it.id}" }) { ep ->
                EpisodeRow(vm, ep, d, pad, tv)
            }
        }
        if (d.cast.isNotEmpty() || d.directors.isNotEmpty()) item(key = "cast") {
            Column(Modifier.padding(horizontal = pad), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (d.directors.isNotEmpty()) Text(stringResource(R.string.details_director, d.directors.joinToString(", ")), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                if (d.cast.isNotEmpty()) {
                    SectionTitle(stringResource(R.string.details_cast))
                    Text(d.cast.take(12).joinToString("  ·  ") { it.name + (it.character?.takeIf { c -> c.isNotBlank() }?.let { c -> " ($c)" } ?: "") }, color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(vm: AppViewModel, ep: Child, show: TitleDetails, pad: androidx.compose.ui.unit.Dp, tv: Boolean) {
    val playable = ep.mediaFileId != null
    FocusBox(
        onClick = {
            if (ep.mediaFileId != null) vm.openPlayer(Route.Player(ep.mediaFileId, ep.id, show.name + " · " + ep.name, if (ep.state == "partial") ep.positionMs else 0, true))
            else vm.push(Route.Details(ep.id, "episode"))
        },
        modifier = Modifier.fillMaxWidth().padding(horizontal = pad).height(if (tv) 96.dp else 80.dp), shape = RoundedCornerShape(12.dp), container = Pms.Surface, focusScale = 1.02f,
    ) {
        Row(Modifier.fillMaxSize().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Picture(vm.img(ep.still), ep.name, Modifier.width(if (tv) 140.dp else 110.dp).fillMaxSize().clipRounded(8.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(R.string.details_episode_title, ep.seasonNumber ?: 0, ep.episodeNumber ?: 0, ep.name),
                    color = Pms.TextHi, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOfNotNull(runtimeText(ep.durationMs), if (ep.state == "watched") "✓" else if (ep.state == "partial") "${formatTime(ep.positionMs)}" else null).joinToString("  ·  "),
                    color = if (ep.state == "watched") Pms.Ok else Pms.TextLow, style = MaterialTheme.typography.labelMedium,
                )
                if (!ep.overview.isNullOrBlank()) Text(ep.overview, color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (!playable) Text("—", color = Pms.TextLow)
        }
    }
}
