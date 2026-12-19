package cz.goedel.irsendhex

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import cz.goedel.irsendhex.ui.DeviceDetailScreen
import cz.goedel.irsendhex.ui.DevicesScreen
import cz.goedel.irsendhex.ui.LogScreen
import cz.goedel.irsendhex.ui.ProgrammingScreen
import cz.goedel.irsendhex.ui.navigation.DeviceDetailRoute
import cz.goedel.irsendhex.ui.navigation.DevicesRoute
import cz.goedel.irsendhex.ui.navigation.LogRoute
import cz.goedel.irsendhex.ui.navigation.Navigator
import cz.goedel.irsendhex.ui.navigation.ProgrammingRoute
import cz.goedel.irsendhex.ui.navigation.TOP_LEVEL_ROUTES
import cz.goedel.irsendhex.ui.navigation.rememberNavigationState
import cz.goedel.irsendhex.ui.theme.IRSendHexTheme
import org.koin.androidx.viewmodel.ext.android.viewModel

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModel()

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                viewModel.onNotificationPermissionGranted()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNotificationPermissionIfNeeded()
        enableEdgeToEdge()
        setContent {
            IRSendHexTheme {
                IRSendHexApp(viewModel)
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permission = Manifest.permission.POST_NOTIFICATIONS
            if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
                notificationPermissionLauncher.launch(permission)
            }
        }
    }
}

@Composable
private fun IRSendHexApp(vm: MainViewModel) {
    val navigationState = rememberNavigationState(
        startRoute = ProgrammingRoute,
        topLevelRoutes = TOP_LEVEL_ROUTES.keys,
    )
    val navigator = remember(navigationState) { Navigator(navigationState) }

    val entryProvider = entryProvider {
        entry<ProgrammingRoute> {
            ProgrammingScreen(
                vm = vm,
                onOpenDevices = { navigator.navigateToTopLevel(DevicesRoute) },
            )
        }
        entry<DevicesRoute> {
            DevicesScreen(
                vm = vm,
                onAddDevice = dropUnlessResumed {
                    navigator.navigate(DeviceDetailRoute(deviceId = null))
                },
                onEditDevice = { id ->
                    navigator.navigate(DeviceDetailRoute(deviceId = id))
                },
                onProgramDevice = { device ->
                    vm.selectDevice(device)
                    navigator.navigateToTopLevel(ProgrammingRoute)
                },
            )
        }
        entry<LogRoute> {
            LogScreen(vm = vm)
        }
        entry<DeviceDetailRoute> { route ->
            DeviceDetailScreen(
                deviceId = route.deviceId,
                vm = vm,
                onBack = { navigator.goBack() },
                onProgramDevice = { device, loadLastProgram ->
                    vm.selectDevice(device, loadLastProgram = loadLastProgram)
                    navigator.goBack()
                    navigator.navigateToTopLevel(ProgrammingRoute)
                },
            )
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            NavigationBar {
                TOP_LEVEL_ROUTES.forEach { (route, item) ->
                    val isSelected = route == navigationState.topLevelRoute
                    val label = stringResource(item.labelRes)
                    NavigationBarItem(
                        selected = isSelected,
                        onClick = {
                            navigator.navigateToTopLevel(route, popToRoot = isSelected)
                        },
                        icon = {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = label,
                            )
                        },
                        label = { Text(label) },
                    )
                }
            }
        },
    ) { innerPadding ->
        NavDisplay(
            entries = navigationState.toDecoratedEntries(entryProvider),
            onBack = { navigator.goBack() },
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        )
    }
}
