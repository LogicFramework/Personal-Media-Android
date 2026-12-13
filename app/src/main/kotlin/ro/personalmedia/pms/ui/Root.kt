package ro.personalmedia.pms.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ro.personalmedia.pms.AppViewModel
import ro.personalmedia.pms.R
import ro.personalmedia.pms.Route
import ro.personalmedia.pms.Stage
import ro.personalmedia.pms.Tab
import ro.personalmedia.pms.ui.common.DetailsScreen
import ro.personalmedia.pms.ui.common.FocusBox
import ro.personalmedia.pms.ui.common.HomeScreen
import ro.personalmedia.pms.ui.common.LibraryScreen
import ro.personalmedia.pms.ui.common.LoadingView
import ro.personalmedia.pms.ui.common.AccountScreen
import ro.personalmedia.pms.ui.common.DevicesScreen
import ro.personalmedia.pms.ui.common.RecoveryScreen
import ro.personalmedia.pms.ui.common.ServerChip
import ro.personalmedia.pms.ui.common.ServersScreen
import ro.personalmedia.pms.ui.common.SwitchDialog
import ro.personalmedia.pms.ui.common.PairingScreen
import ro.personalmedia.pms.ui.common.PlayerScreen
import ro.personalmedia.pms.ui.common.Pms
import ro.personalmedia.pms.ui.common.PmsTheme
import ro.personalmedia.pms.ui.common.SearchScreen
import ro.personalmedia.pms.ui.common.ServerScreen
import ro.personalmedia.pms.ui.common.SettingsScreen
import ro.personalmedia.pms.ui.common.SignInScreen

@Composable
fun PmsRoot(vm: AppViewModel) {
    val tv = vm.isTv
    PmsTheme(tv) {
        val stage by vm.stage.collectAsState()
        val context = androidx.compose.ui.platform.LocalContext.current
        // The server-hosted reCAPTCHA page opens in the system browser. No token is ever part of this address.
        LaunchedEffect(Unit) {
            vm.openBrowser.collect { url ->
                runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
        }
        BackHandler(enabled = stage == Stage.Connect || stage == Stage.Auth) { if (!vm.back()) (context as? android.app.Activity)?.finish() }
        Box(Modifier.fillMaxSize().background(Pms.Bg)) {
            when (val s = stage) {
                Stage.Booting -> LoadingView()
                Stage.Connect -> ServerScreen(vm, tv)
                Stage.Auth -> {
                    val flow by vm.signInFlow.collectAsState()
                    val f = flow
                    if (tv || f == null) PairingScreen(vm) else SignInScreen(vm, f, tv = false)
                }
                is Stage.Problem -> RecoveryScreen(vm, s, tv)
                Stage.Main -> MainShell(vm, tv)
            }
            SwitchDialog(vm)
        }
    }
}

private data class NavItem(val tab: Tab, val label: Int, val icon: Int)

private val items = listOf(
    NavItem(Tab.Home, R.string.tab_home, R.drawable.ic_home),
    NavItem(Tab.Movies, R.string.tab_movies, R.drawable.ic_movie),
    NavItem(Tab.Shows, R.string.tab_shows, R.drawable.ic_tv),
    NavItem(Tab.Search, R.string.tab_search, R.drawable.ic_search),
)

@Composable
private fun MainShell(vm: AppViewModel, tv: Boolean) {
    val stack by vm.stack.collectAsState()
    val tab by vm.tab.collectAsState()
    BackHandler(enabled = stack.isNotEmpty() || tab != Tab.Home) { vm.back() }

    when (val top = stack.lastOrNull()) {
        is Route.Player -> Box(Modifier.fillMaxSize().background(Pms.Bg)) { PlayerScreen(vm, top, tv) }
        is Route.Details -> Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
            DetailsScreen(vm, top, tv)
            BackFab(vm)
        }
        Route.Settings -> Shell(vm, tv, tab, showTab = false) { SettingsScreen(vm, tv) }
        Route.Servers -> Shell(vm, tv, tab, showTab = false) { ServersScreen(vm) }
        Route.Devices -> Shell(vm, tv, tab, showTab = false) { DevicesScreen(vm) }
        Route.Account -> Shell(vm, tv, tab, showTab = false) { AccountScreen(vm) }
        null -> Shell(vm, tv, tab, showTab = true) {
            when (tab) {
                Tab.Home -> HomeScreen(vm, tv)
                Tab.Movies -> LibraryScreen(vm, "movie", tv)
                Tab.Shows -> LibraryScreen(vm, "show", tv)
                Tab.Search -> SearchScreen(vm, tv)
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.BackFabInner(vm: AppViewModel) {
    FocusBox({ vm.back() }, Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.safeDrawing).padding(10.dp).size(44.dp), shape = RoundedCornerShape(22.dp), container = Color0x99) {
        Text("←", color = Pms.TextHi, style = MaterialTheme.typography.titleLarge)
    }
}

private val Color0x99 = androidx.compose.ui.graphics.Color(0x99000000)

@Composable
private fun BackFab(vm: AppViewModel) = Box(Modifier.fillMaxSize()) { BackFabInner(vm) }

/** Navigation chrome: a top bar on television, a rail on wide or short screens, a bottom bar on portrait phones. */
@Composable
private fun Shell(vm: AppViewModel, tv: Boolean, tab: Tab, showTab: Boolean, content: @Composable () -> Unit) {
    val cfg = LocalConfiguration.current
    val landscape = cfg.screenWidthDp > cfg.screenHeightDp
    when {
        tv -> Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.app_short), color = Pms.Accent, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(end = 6.dp))
                ServerChip(vm, Modifier.padding(end = 12.dp))
                items.forEach { n -> TopTab(stringResource(n.label), showTab && tab == n.tab) { vm.selectTab(n.tab) } }
                Box(Modifier.weight(1f))
                TopTab(stringResource(R.string.tab_settings), !showTab) { vm.push(Route.Settings) }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        }
        landscape -> Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Column(Modifier.fillMaxHeight().width(84.dp).background(Pms.Surface).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
                items.forEach { n -> NavButton(n, showTab && tab == n.tab, vertical = true) { vm.selectTab(n.tab) } }
                NavButton(NavItem(Tab.Home, R.string.tab_settings, R.drawable.ic_settings), !showTab, vertical = true) { vm.push(Route.Settings) }
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                ServerChip(vm, Modifier.padding(start = 12.dp, top = 6.dp))
                Box(Modifier.weight(1f).fillMaxWidth()) { content() }
            }
        }
        else -> Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            ServerChip(vm, Modifier.padding(start = 12.dp, top = 6.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
            Row(Modifier.fillMaxWidth().background(Pms.Surface).padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                items.forEach { n -> NavButton(n, showTab && tab == n.tab, vertical = false) { vm.selectTab(n.tab) } }
                NavButton(NavItem(Tab.Home, R.string.tab_settings, R.drawable.ic_settings), !showTab, vertical = false) { vm.push(Route.Settings) }
            }
        }
    }
}

@Composable
private fun TopTab(label: String, selected: Boolean, onClick: () -> Unit) {
    FocusBox(onClick, Modifier.height(44.dp), shape = RoundedCornerShape(22.dp), container = if (selected) Pms.SurfaceTop else Pms.Bg, focusScale = 1.06f) {
        Text(label, Modifier.padding(horizontal = 20.dp), color = if (selected) Pms.AccentHi else Pms.TextHi, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun NavButton(n: NavItem, selected: Boolean, vertical: Boolean, onClick: () -> Unit) {
    FocusBox(onClick, Modifier.then(if (vertical) Modifier.width(72.dp).height(64.dp) else Modifier.width(76.dp).height(56.dp)), shape = RoundedCornerShape(14.dp), container = if (selected) Pms.SurfaceTop else Pms.Surface) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Icon(painterResource(n.icon), contentDescription = null, tint = if (selected) Pms.Accent else Pms.TextMid, modifier = Modifier.size(24.dp))
            Text(stringResource(n.label), color = if (selected) Pms.TextHi else Pms.TextMid, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}
