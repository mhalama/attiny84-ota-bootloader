package cz.goedel.irsendhex.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.savedstate.serialization.SavedStateConfiguration
import cz.goedel.irsendhex.R
import cz.goedel.irsendhex.ui.icons.DeveloperBoardIcon
import cz.goedel.irsendhex.ui.icons.LogIcon
import cz.goedel.irsendhex.ui.icons.SensorsIcon
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass

@Serializable
data object ProgrammingRoute : NavKey

@Serializable
data object DevicesRoute : NavKey

@Serializable
data object LogRoute : NavKey

@Serializable
data class DeviceDetailRoute(val deviceId: Long? = null) : NavKey

data class NavBarItem(
    val icon: ImageVector,
    @param:StringRes val labelRes: Int,
)

val TOP_LEVEL_ROUTES: Map<NavKey, NavBarItem> = linkedMapOf(
    ProgrammingRoute to NavBarItem(
        icon = SensorsIcon,
        labelRes = R.string.nav_programming,
    ),
    DevicesRoute to NavBarItem(
        icon = DeveloperBoardIcon,
        labelRes = R.string.nav_devices,
    ),
    LogRoute to NavBarItem(
        icon = LogIcon,
        labelRes = R.string.nav_log,
    ),
)

private val AppNavSavedStateConfiguration = SavedStateConfiguration {
    serializersModule = SerializersModule {
        polymorphic(NavKey::class) {
            subclass(ProgrammingRoute::class)
            subclass(DevicesRoute::class)
            subclass(LogRoute::class)
            subclass(DeviceDetailRoute::class)
        }
    }
}

/**
 * Navigation 3 multi-back-stack state that persists across configuration changes and process death.
 */
@Composable
fun rememberNavigationState(
    startRoute: NavKey,
    topLevelRoutes: Set<NavKey>,
): NavigationState {
    val routeList = remember(topLevelRoutes) { topLevelRoutes.toList() }
    val topLevelRouteSaver = remember(routeList, startRoute) {
        Saver<MutableState<NavKey>, Int>(
            save = { state -> routeList.indexOf(state.value).takeIf { it >= 0 } ?: 0 },
            restore = { index -> mutableStateOf(routeList.getOrElse(index) { startRoute }) },
        )
    }
    val topLevelRoute = rememberSaveable(saver = topLevelRouteSaver) {
        mutableStateOf(startRoute)
    }

    val backStacks = topLevelRoutes.associateWith { key ->
        rememberNavBackStack(AppNavSavedStateConfiguration, key)
    }

    return remember(startRoute, topLevelRoutes) {
        NavigationState(
            startRoute = startRoute,
            topLevelRoute = topLevelRoute,
            backStacks = backStacks,
        )
    }
}

class NavigationState(
    val startRoute: NavKey,
    topLevelRoute: MutableState<NavKey>,
    val backStacks: Map<NavKey, NavBackStack<NavKey>>,
) {
    var topLevelRoute: NavKey by topLevelRoute

    @Composable
    fun toDecoratedEntries(
        entryProvider: (NavKey) -> NavEntry<NavKey>,
    ): List<NavEntry<NavKey>> {
        val decoratedEntries = backStacks.mapValues { (_, stack) ->
            val decorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator<NavKey>(),
                rememberViewModelStoreNavEntryDecorator<NavKey>(),
            )
            rememberDecoratedNavEntries(
                backStack = stack,
                entryDecorators = decorators,
                entryProvider = entryProvider,
            )
        }

        return getTopLevelRoutesInUse().flatMap { decoratedEntries[it] ?: emptyList() }
    }

    private fun getTopLevelRoutesInUse(): List<NavKey> =
        if (topLevelRoute == startRoute) {
            listOf(startRoute)
        } else {
            listOf(startRoute, topLevelRoute)
        }
}

/**
 * Handles forward and back navigation across the top-level tabs and their nested stacks.
 */
class Navigator(val state: NavigationState) {
    fun navigate(route: NavKey) {
        if (route in state.backStacks.keys) {
            state.topLevelRoute = route
        } else {
            state.backStacks[state.topLevelRoute]?.add(route)
        }
    }

    fun navigateToTopLevel(route: NavKey, popToRoot: Boolean = false) {
        if (route !in state.backStacks.keys) return
        state.topLevelRoute = route
        if (popToRoot) {
            val stack = state.backStacks[route] ?: return
            while (stack.size > 1) {
                stack.removeLastOrNull()
            }
        }
    }

    fun goBack() {
        val currentStack = state.backStacks[state.topLevelRoute]
            ?: error("Stack for ${state.topLevelRoute} not found")
        val currentRoute = currentStack.last()
        if (currentRoute == state.topLevelRoute) {
            state.topLevelRoute = state.startRoute
        } else {
            currentStack.removeLastOrNull()
        }
    }
}
