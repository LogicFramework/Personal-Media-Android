package ro.personalmedia.pms.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import ro.personalmedia.pms.data.Slide
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import ro.personalmedia.pms.AppViewModel
import ro.personalmedia.pms.Loadable
import ro.personalmedia.pms.R
import ro.personalmedia.pms.Route
import ro.personalmedia.pms.data.Card
import ro.personalmedia.pms.data.unwatchedTargetId
import ro.personalmedia.pms.data.Home
import ro.personalmedia.pms.data.SearchResults

private fun open(vm: AppViewModel, c: Card) {
    // An episode card opens the episode; a show or movie opens its own page.
    vm.push(Route.Details(c.id, c.kind))
}

@Composable
fun HomeScreen(vm: AppViewModel, tv: Boolean) {
    val home by vm.home.collectAsState()
    when (val h = home) {
        Loadable.Loading -> LoadingView()
        is Loadable.Failed -> MessageView(stringResource(R.string.offline_title), errorText(h.error), action = stringResource(R.string.retry), onAction = { vm.refreshHome(initial = true) })
        is Loadable.Ready -> {
            val refreshing by vm.homeRefreshing.collectAsState()
            RefreshNote(vm)
            UnwatchedDialog(vm)
            PullRefresh(refreshing, tv, { vm.pullHome() }) { HomeContent(vm, h.value, tv) }
        }
    }
}

/** Pull down on a phone or tablet to load again. A television has no touch, so there it adds nothing. */
@Composable
fun PullRefresh(refreshing: Boolean, tv: Boolean, onRefresh: () -> Unit, content: @Composable () -> Unit) {
    if (tv) { content(); return }
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) { content() }
}

/** Shows once, as a short message, that a refresh failed; the old content stays on screen. */
@Composable
fun RefreshNote(vm: AppViewModel) {
    val note by vm.refreshNote.collectAsState()
    val done by vm.unwatchedDone.collectAsState()
    val ctx = LocalContext.current
    val text = note?.let { errorText(it) }
    val doneText = stringResource(R.string.card_unwatched_done)
    LaunchedEffect(note) {
        if (text != null) { Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show(); vm.clearRefreshNote() }
    }
    LaunchedEffect(done) {
        if (done) { Toast.makeText(ctx, doneText, Toast.LENGTH_LONG).show(); vm.clearUnwatchedDone() }
    }
}

/** The yes/no after a long press on a Continue watching card. */
@Composable
fun UnwatchedDialog(vm: AppViewModel) {
    val card by vm.unwatchedAsk.collectAsState()
    val c = card ?: return
    androidx.compose.material3.AlertDialog(
        onDismissRequest = vm::cancelUnwatched,
        containerColor = Pms.Surface,
        title = { Text(cardTitle(c), color = Pms.TextHi) },
        text = { Text(stringResource(R.string.card_unwatched_body), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = { PmsButton(stringResource(R.string.details_mark_unwatched), { vm.markUnwatched(c) }) },
        dismissButton = { PmsButton(stringResource(R.string.cancel), vm::cancelUnwatched, primary = false) },
    )
}

@Composable
private fun HomeContent(vm: AppViewModel, home: Home, tv: Boolean) {
    if (home.featured == null && home.continueWatching.isEmpty() && home.recent.isEmpty()) {
        LazyColumn(Modifier.fillMaxSize()) {
            item { MessageView(stringResource(R.string.home_empty_title), stringResource(R.string.home_empty_body), Modifier.fillParentMaxSize()) }
        }
        return
    }
    val state = rememberLazyListState()
    val pad = if (tv) 48.dp else 16.dp
    val slides by vm.slides.collectAsState()
    val unwatchedMovies by vm.unwatchedMovies.collectAsState()
    // The order of the web home page: continue, not watched yet, newest.
    val rows = buildList {
        if (home.continueWatching.isNotEmpty()) add("continue" to home.continueWatching)
        if (unwatchedMovies.isNotEmpty()) add("unwatched-movies" to unwatchedMovies)
        if (home.recent.isNotEmpty()) add("recent" to home.recent)
    }
    val savedRow = vm.lastFocus["home.row"]?.toInt()
    val heroFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (!tv) return@LaunchedEffect
        if (savedRow != null && savedRow in rows.indices) state.scrollToItem(savedRow + 1)
        // First visit on a TV: the remote must land on content, not on the tab bar.
        else if (home.featured != null) { delay(80); runCatching { heroFocus.requestFocus() } }
    }
    LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(if (tv) 28.dp else 20.dp)) {
        item(key = "hero") {
            // A television keeps the one large title: a slider would need its own remote handling.
            if (!tv && slides.size > 1) HeroSlider(vm, slides)
            else home.featured?.let { Hero(vm, it.title, it.mediaFileId ?: it.title.mediaFileId, it.backdrop, it.overview, tv, heroFocus) }
        }
        rows.forEachIndexed { index, (kind, cards) ->
            item(key = kind) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionTitle(stringResource(when (kind) { "continue" -> R.string.home_continue; "unwatched-movies" -> R.string.home_unwatched_movies; else -> R.string.home_recent }), Modifier.padding(horizontal = pad))
                    CardRow(vm, cards, tv, pad, rowId = index, restore = savedRow == index, canMarkUnwatched = kind == "continue")
                }
            }
        }
    }
}

/** The large titles of Home, swiped sideways; the dots say which of them is showing. */
@Composable
private fun HeroSlider(vm: AppViewModel, slides: List<Slide>) {
    val pager = rememberPagerState { slides.size }
    Box {
        HorizontalPager(state = pager, key = { slides.getOrNull(it)?.card?.let { c -> "${c.kind}-${c.id}" } ?: it }) { page ->
            val sl = slides.getOrNull(page) ?: return@HorizontalPager
            Hero(vm, sl.card, sl.fileId, sl.backdrop, sl.overview, tv = false, focus = remember { FocusRequester() })
        }
        Row(Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(slides.size) { i -> Box(Modifier.size(7.dp).clip(CircleShape).background(if (i == pager.currentPage) Pms.Accent else Pms.TextLow.copy(alpha = 0.6f))) }
        }
    }
}

@Composable
private fun Hero(vm: AppViewModel, card: Card, fileId: Long?, backdrop: String?, overview: String?, tv: Boolean, focus: FocusRequester) {
    val h = if (tv) 340.dp else 220.dp
    Box(Modifier.fillMaxWidth().height(h)) {
        Picture(vm.img(backdrop) ?: vm.img(card.poster), card.name, Modifier.fillMaxSize(), ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Pms.ScrimBrush))
        Column(Modifier.align(Alignment.BottomStart).padding(horizontal = if (tv) 48.dp else 16.dp, vertical = 16.dp).fillMaxWidth(if (tv) 0.6f else 1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(card.name, style = MaterialTheme.typography.displayLarge, color = Pms.TextHi, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!overview.isNullOrBlank()) Text(overview, style = MaterialTheme.typography.bodyMedium, color = Pms.TextMid, maxLines = if (tv) 3 else 2, overflow = TextOverflow.Ellipsis)
            PmsButton(stringResource(if (card.state == "partial") R.string.details_resume_short else R.string.details_play), {
                // The hero button does what it says: play (or resume) when there is a file, otherwise open the page.
                if (fileId != null && (card.kind == "movie" || card.kind == "episode")) {
                    vm.openPlayer(Route.Player(fileId, card.id, card.name, if (card.state == "partial") card.positionMs else 0, card.kind == "episode"))
                } else open(vm, card)
            }, Modifier.padding(top = 6.dp), focusRequester = focus)
        }
    }
}

@Composable
fun CardRow(vm: AppViewModel, cards: List<Card>, tv: Boolean, pad: androidx.compose.ui.unit.Dp, rowId: Int, restore: Boolean, canMarkUnwatched: Boolean = false) {
    val rowState = rememberLazyListState()
    val requesters = remember { mutableMapOf<Long, FocusRequester>() }
    val saved = vm.lastFocus["home"]
    LaunchedEffect(cards) {
        if (tv && restore && saved != null) {
            val i = cards.indexOfFirst { it.id == saved }
            if (i >= 0) { rowState.scrollToItem(i); delay(60); runCatching { requesters[saved]?.requestFocus() } }
        }
    }
    LazyRow(state = rowState, contentPadding = PaddingValues(horizontal = pad), horizontalArrangement = Arrangement.spacedBy(if (tv) 18.dp else 12.dp)) {
        itemsIndexed(cards, key = { i, c -> "${c.kind}-${c.id}-$i" }) { _, c ->
            val requester = remember { FocusRequester() }.also { requesters[c.id] = it }
            PosterCard(
                c, vm.img(c.poster), if (tv) 170.dp else 118.dp, { open(vm, c) },
                focusRequester = requester,
                onFocused = { vm.lastFocus["home"] = c.id; vm.lastFocus["home.row"] = rowId.toLong() },
                onLongClick = if (canMarkUnwatched && c.unwatchedTargetId() != null) ({ vm.askUnwatched(c) }) else null,
            )
        }
    }
}

@Composable
fun LibraryScreen(vm: AppViewModel, kind: String, tv: Boolean) {
    val grids by vm.grids.collectAsState()
    val g = grids[kind] ?: ro.personalmedia.pms.GridState()
    val state = rememberLazyGridState()
    val requesters = remember { mutableMapOf<Long, FocusRequester>() }
    val saved = vm.lastFocus["grid.$kind"]
    LaunchedEffect(kind) { if (g.page == 0) vm.loadGrid(kind, reset = true) }
    LaunchedEffect(state, g.items.size) {
        snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
            if (last >= g.items.size - 12) vm.loadGrid(kind)
        }
    }
    LaunchedEffect(Unit) {
        if (tv && saved != null) {
            val i = g.items.indexOfFirst { it.id == saved }
            if (i >= 0) { state.scrollToItem(i + 1); delay(80); runCatching { requesters[saved]?.requestFocus() } }
        }
    }
    val pad = if (tv) 48.dp else 12.dp
    RefreshNote(vm)
    PullRefresh(g.refreshing, tv, { vm.pullGrid(kind) }) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(if (tv) 170.dp else 112.dp), state = state, modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = pad, end = pad, top = 8.dp, bottom = 32.dp),
        horizontalArrangement = Arrangement.spacedBy(if (tv) 18.dp else 10.dp), verticalArrangement = Arrangement.spacedBy(if (tv) 24.dp else 16.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "filters") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 4.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val sorts = listOf("name" to R.string.sort_name, "added" to R.string.sort_added, "year" to R.string.sort_year, "rating" to R.string.sort_rating)
                    sorts.forEach { (s, label) -> item(key = "s$s") { Chip(stringResource(label), g.sort == s, { vm.loadGrid(kind, reset = true, sort = s) }) } }
                    item(key = "sep") { Box(Modifier.width(12.dp)) }
                    val states = listOf(null to R.string.filter_all, "unwatched" to R.string.filter_unwatched, "partial" to R.string.filter_partial, "watched" to R.string.filter_watched)
                    states.forEach { (s, label) -> item(key = "f${s ?: "all"}") { Chip(stringResource(label), g.state == s, { vm.loadGrid(kind, reset = true, state = s ?: "") }) } }
                }
                if (g.total > 0) Text(stringResource(R.string.list_count, g.total), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium)
            }
        }
        if (g.items.isEmpty() && !g.loading && g.error == null && g.page > 0) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
                MessageView(stringResource(R.string.list_empty_title), stringResource(R.string.list_empty_body), Modifier.height(320.dp))
            }
        }
        gridItemsIndexed(g.items, key = { _, c -> "${c.kind}-${c.id}" }) { _, c ->
            val requester = remember { FocusRequester() }.also { requesters[c.id] = it }
            PosterCard(
                c, vm.img(c.poster), if (tv) 170.dp else 112.dp, { open(vm, c) },
                focusRequester = requester, onFocused = { vm.lastFocus["grid.$kind"] = c.id },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (g.loading) item(span = { GridItemSpan(maxLineSpan) }, key = "loading") {
            Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Pms.Accent) }
        }
        g.error?.let { e ->
            item(span = { GridItemSpan(maxLineSpan) }, key = "error") {
                MessageView(stringResource(R.string.offline_title), errorText(e), Modifier.height(280.dp), action = stringResource(R.string.retry), onAction = { vm.loadGrid(kind, reset = g.items.isEmpty()) })
            }
        }
    }
    }
}

@Composable
fun SearchScreen(vm: AppViewModel, tv: Boolean) {
    var q by rememberSaveable { mutableStateOf("") }
    var result by remember { mutableStateOf<Loadable<SearchResults>?>(null) }
    LaunchedEffect(q) {
        val query = q.trim()
        if (query.length < 2) { result = null; return@LaunchedEffect }
        delay(350)
        result = Loadable.Loading
        vm.call { it.search(query) }.onSuccess { result = Loadable.Ready(it) }.onFailure { result = Loadable.Failed(it as ro.personalmedia.pms.data.ApiException) }
    }
    val pad = if (tv) 48.dp else 16.dp
    Column(Modifier.fillMaxSize().padding(top = 8.dp)) {
        OutlinedTextField(
            value = q, onValueChange = { q = it }, singleLine = true, placeholder = { Text(stringResource(R.string.search_hint)) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = pad),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Pms.Accent, unfocusedBorderColor = Pms.Outline, focusedTextColor = Pms.TextHi, unfocusedTextColor = Pms.TextHi, cursorColor = Pms.Accent),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Search),
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (val r = result) {
                null -> Text(stringResource(R.string.search_min), color = Pms.TextLow, modifier = Modifier.padding(pad), style = MaterialTheme.typography.bodyMedium)
                Loadable.Loading -> LoadingView()
                is Loadable.Failed -> MessageView(stringResource(R.string.offline_title), errorText(r.error))
                is Loadable.Ready -> {
                    val s = r.value
                    if (s.movies.isEmpty() && s.shows.isEmpty() && s.episodes.isEmpty() && s.people.isEmpty()) {
                        MessageView(stringResource(R.string.list_empty_title), stringResource(R.string.search_empty, q.trim()))
                    } else LazyColumn(contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        if (s.movies.isNotEmpty()) item { ResultRow(vm, R.string.search_movies, s.movies, tv, pad) }
                        if (s.shows.isNotEmpty()) item { ResultRow(vm, R.string.search_shows, s.shows, tv, pad) }
                        if (s.episodes.isNotEmpty()) {
                            item { SectionTitle(stringResource(R.string.search_episodes), Modifier.padding(horizontal = pad)) }
                            itemsIndexed(s.episodes.take(20), key = { i, e -> "e${e.id}-$i" }) { _, e ->
                                TextRow(
                                    (e.show?.name?.let { "$it · " } ?: "") + (if (e.seasonNumber != null && e.episodeNumber != null) "S%02dE%02d ".format(e.seasonNumber, e.episodeNumber) else "") + e.name,
                                    pad,
                                ) { vm.push(Route.Details(e.id, "episode")) }
                            }
                        }
                        if (s.people.isNotEmpty()) {
                            item { SectionTitle(stringResource(R.string.search_people), Modifier.padding(horizontal = pad)) }
                            s.people.take(6).forEach { person ->
                                itemsIndexed(person.titles.take(8), key = { i, t -> "p${person.name}${t.id}-$i" }) { i, t ->
                                    TextRow((if (i == 0) person.name + " — " else "      ") + t.name + (t.year?.let { " ($it)" } ?: ""), pad) { vm.push(Route.Details(t.id, t.kind)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultRow(vm: AppViewModel, title: Int, cards: List<Card>, tv: Boolean, pad: androidx.compose.ui.unit.Dp) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(stringResource(title), Modifier.padding(horizontal = pad))
        LazyRow(contentPadding = PaddingValues(horizontal = pad), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(cards, key = { i, c -> "${c.kind}-${c.id}-$i" }) { _, c -> PosterCard(c, vm.img(c.poster), if (tv) 150.dp else 112.dp, { open(vm, c) }) }
        }
    }
}

@Composable
fun TextRow(text: String, pad: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    FocusBox(onClick, Modifier.fillMaxWidth().padding(horizontal = pad).height(48.dp), shape = RoundedCornerShape(10.dp), container = Pms.Surface) {
        Text(text, Modifier.fillMaxWidth().padding(horizontal = 14.dp), color = Pms.TextHi, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

