package com.exaapk.app.ui.nav

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.exaapk.app.AppContainer
import com.exaapk.app.core.AuthState
import com.exaapk.app.ui.auth.SignInScreen
import com.exaapk.app.ui.components.ExaWordmark
import com.exaapk.app.ui.discover.DiscoverScreen
import com.exaapk.app.ui.home.HomeScreen
import com.exaapk.app.ui.library.LibraryScreen
import com.exaapk.app.ui.settings.SettingsScreen
import com.exaapk.app.ui.theme.ExaTheme
import com.exaapk.app.ui.thread.ThreadScreen
import kotlinx.coroutines.flow.filterNotNull

/** The process-wide [AppContainer]; provided by MainActivity. Screens receive it explicitly as `container`. */
val LocalAppContainer = staticCompositionLocalOf<AppContainer> { error("LocalAppContainer is not provided") }

/** Route names. `thread/{id}` takes a thread id; everything else is argument-free. */
object Routes {
    const val TABS = "tabs"
    const val HOME = "home"
    const val DISCOVER = "discover"
    const val LIBRARY = "library"
    const val SETTINGS = "settings"
    const val THREAD = "thread/{id}"
    fun thread(id: String) = "thread/$id"
}

/**
 * Root of the UI: theme from settings, then auth gating.
 * Loading → splash, SignedOut → [SignInScreen], SignedIn → [SignedInNavHost].
 */
@Composable
fun AppNavHost(container: AppContainer) {
    val settings by container.settings.settings.collectAsStateWithLifecycle()
    val auth by container.auth.state.collectAsStateWithLifecycle()

    ExaTheme(settings.theme) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            // Keyed on the state kind so a session refresh inside SignedIn keeps the nav stack.
            Crossfade(targetState = auth.gate(), animationSpec = tween(220), label = "auth-gate") { gate ->
                when (gate) {
                    Gate.LOADING -> Splash()
                    Gate.SIGNED_OUT -> SignInScreen(container)
                    Gate.SIGNED_IN -> SignedInNavHost(container)
                }
            }
        }
    }
}

private enum class Gate { LOADING, SIGNED_OUT, SIGNED_IN }

private fun AuthState.gate(): Gate = when (this) {
    AuthState.Loading -> Gate.LOADING
    AuthState.SignedOut -> Gate.SIGNED_OUT
    is AuthState.SignedIn -> Gate.SIGNED_IN
}

@Composable
private fun Splash() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        ExaWordmark(height = 44.dp)
    }
}

/**
 * Outer stack: the tab shell, plus thread and settings pushed over it (covering the bottom bar).
 * Thread and settings are edge-to-edge and handle their own insets.
 */
@Composable
private fun SignedInNavHost(container: AppContainer) {
    val nav = rememberNavController()
    val openThread: (String) -> Unit = { id -> nav.navigate(Routes.thread(id)) { launchSingleTop = true } }
    val openSettings: () -> Unit = { nav.navigate(Routes.SETTINGS) { launchSingleTop = true } }

    // Text shared from another app goes to Home, whatever is open; TabShell switches the tab.
    LaunchedEffect(nav) {
        container.sharedQuestion.filterNotNull().collect { nav.popBackStack(Routes.TABS, inclusive = false) }
    }

    // The stack's ViewModels live in their own store, kept across rotation. Leaving composition
    // (sign-out) does not pop the entries, so the store is cleared here or every sign-in would
    // leave another set of screens' ViewModels running.
    val store = viewModel { SignedInStore() }
    val activity = LocalActivity.current
    DisposableEffect(store) {
        onDispose { if (activity?.isChangingConfigurations != true) store.viewModelStore.clear() }
    }

    CompositionLocalProvider(LocalViewModelStoreOwner provides store) {
        NavHost(
            navController = nav,
            startDestination = Routes.TABS,
            enterTransition = { slideIntoContainer(SlideDirection.Start, tween(280), initialOffset = { it / 4 }) + fadeIn(tween(280)) },
            exitTransition = { fadeOut(tween(180)) },
            popEnterTransition = { fadeIn(tween(220)) },
            popExitTransition = { slideOutOfContainer(SlideDirection.End, tween(240), targetOffset = { it / 4 }) + fadeOut(tween(200)) },
        ) {
            composable(Routes.TABS) {
                TabShell(container, onOpenThread = openThread, onOpenSettings = openSettings)
            }
            // Back is ignored once the entry stops being resumed: a second tap during the pop animation
            // would otherwise pop the tab shell too and leave an empty screen.
            composable(Routes.THREAD, arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                val id = requireNotNull(entry.arguments?.getString("id"))
                ThreadScreen(container, threadId = id, onBack = dropUnlessResumed { nav.popBackStack() }, onOpenThread = openThread)
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(container, onBack = dropUnlessResumed { nav.popBackStack() })
            }
        }
    }
}

/** Owner of the signed-in stack's ViewModels; survives configuration changes with the activity. */
private class SignedInStore : ViewModel(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()

    override fun onCleared() = viewModelStore.clear()
}

private enum class Tab(val route: String, val label: String, val icon: ImageVector, val selectedIcon: ImageVector) {
    HOME(Routes.HOME, "Home", Icons.Outlined.Search, Icons.Filled.Search),
    DISCOVER(Routes.DISCOVER, "Discover", Icons.Outlined.Explore, Icons.Filled.Explore),
    LIBRARY(Routes.LIBRARY, "Library", Icons.Outlined.ViewAgenda, Icons.Filled.ViewAgenda),
}

/**
 * Home / Discover / Library with a bottom bar. The scaffold owns insets here: each tab gets a
 * content area already inset for the status bar and the bottom bar, with those insets consumed,
 * so a tab can still add `imePadding()` for its own ask bar.
 */
@Composable
private fun TabShell(
    container: AppContainer,
    onOpenThread: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val tabs = rememberNavController()
    val shell = checkNotNull(LocalViewModelStoreOwner.current)
    LaunchedEffect(tabs) {
        container.sharedQuestion.filterNotNull().collect { if (tabs.currentDestination?.route != Routes.HOME) tabs.openTab(Routes.HOME) }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        bottomBar = { BottomBar(tabs) },
    ) { padding ->
        NavHost(
            navController = tabs,
            startDestination = Routes.HOME,
            modifier = Modifier.padding(padding).consumeWindowInsets(padding),
            enterTransition = { fadeIn(tween(160)) },
            exitTransition = { fadeOut(tween(120)) },
        ) {
            composable(Routes.HOME) { HomeScreen(container, onOpenThread = onOpenThread, onOpenSettings = onOpenSettings) }
            composable(Routes.DISCOVER) { DiscoverScreen(container, onOpenThread = onOpenThread, onOpenSettings = onOpenSettings) }
            composable(Routes.LIBRARY) { LibraryScreen(container, onOpenThread = onOpenThread, onOpenSettings = onOpenSettings, owner = shell) }
        }
    }
}

private fun NavHostController.openTab(route: String) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

private val BottomBarHeight: Dp = 60.dp

/** Flat Perplexity-style bar: hairline top border, icon over a small label, no indicator pill. */
@Composable
private fun BottomBar(tabs: NavHostController) {
    val colors = ExaTheme.colors
    val entry by tabs.currentBackStackEntryAsState()
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.background)
            .navigationBarsPadding(),
    ) {
        HorizontalDivider(thickness = Dp.Hairline, color = colors.border)
        Row(Modifier.fillMaxWidth().height(BottomBarHeight), horizontalArrangement = Arrangement.SpaceEvenly) {
            Tab.entries.forEach { tab ->
                val selected = entry?.destination?.hierarchy?.any { it.route == tab.route } == true
                BottomBarItem(
                    tab = tab,
                    selected = selected,
                    onClick = {
                        if (selected) return@BottomBarItem
                        tabs.openTab(tab.route)
                    },
                )
            }
        }
    }
}

@Composable
private fun RowScope.BottomBarItem(tab: Tab, selected: Boolean, onClick: () -> Unit) {
    val colors = ExaTheme.colors
    val tint = if (selected) colors.textPrimary else colors.textSubtle
    Column(
        Modifier
            .weight(1f)
            .fillMaxHeight()
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(if (selected) tab.selectedIcon else tab.icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(3.dp))
        Text(tab.label, style = MaterialTheme.typography.labelSmall, color = tint)
    }
}
