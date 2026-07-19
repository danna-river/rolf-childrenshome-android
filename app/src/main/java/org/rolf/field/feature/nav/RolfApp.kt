package org.rolf.field.feature.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import org.rolf.field.RolfFieldApp
import org.rolf.field.core.data.Session
import org.rolf.field.di.AppContainer
import org.rolf.field.feature.auth.LockScreen
import org.rolf.field.feature.auth.SignInScreen
import org.rolf.field.feature.child.ChildProfileScreen
import org.rolf.field.feature.childedit.ChildEditScreen
import org.rolf.field.feature.registry.RegistryScreen
import org.rolf.field.feature.sync.ConflictScreen
import org.rolf.field.feature.sync.SyncCenterScreen

object Routes {
    const val SIGN_IN = "sign_in"
    const val LOCK = "lock"
    const val REGISTRY = "registry"
    const val SYNC_CENTER = "sync_center"
    const val NEW_CHILD = "child/new"
    fun childProfile(localId: String) = "child/$localId"
    const val CHILD_PROFILE = "child/{localId}"
    fun childEdit(localId: String) = "child/$localId/edit"
    const val CHILD_EDIT = "child/{localId}/edit"
    fun conflict(opId: String) = "conflict/$opId"
    const val CONFLICT = "conflict/{opId}"
}

/** Resolves the process-wide dependency container from any composable. */
@Composable
fun appContainer(): AppContainer =
    (LocalContext.current.applicationContext as RolfFieldApp).container

@Composable
fun RolfApp() {
    val container = appContainer()
    val navController: NavHostController = rememberNavController()
    val session by container.sessionRepository.session
        .collectAsState(initial = null)

    // Unlocked for the process lifetime once verified; relaunching re-locks.
    var unlocked by remember { mutableStateOf(false) }

    val current: Session? = session
    if (current == null) return // First DataStore read is in flight.

    val start = when {
        !current.enrolled -> Routes.SIGN_IN
        !unlocked -> Routes.LOCK
        else -> Routes.REGISTRY
    }

    NavHost(navController = navController, startDestination = start) {
        composable(Routes.SIGN_IN) {
            SignInScreen(
                onSignedIn = {
                    unlocked = true
                    navController.navigate(Routes.REGISTRY) { popUpTo(0) }
                },
            )
        }
        composable(Routes.LOCK) {
            LockScreen(
                session = current,
                onUnlocked = {
                    unlocked = true
                    navController.navigate(Routes.REGISTRY) { popUpTo(0) }
                },
                onLeaseExpired = {
                    navController.navigate(Routes.SIGN_IN) { popUpTo(0) }
                },
            )
        }
        composable(Routes.REGISTRY) {
            RegistryScreen(
                onOpenChild = { navController.navigate(Routes.childProfile(it)) },
                onRegisterChild = { navController.navigate(Routes.NEW_CHILD) },
                onOpenSyncCenter = { navController.navigate(Routes.SYNC_CENTER) },
            )
        }
        composable(Routes.CHILD_PROFILE) { entry ->
            val localId = entry.arguments?.getString("localId") ?: return@composable
            ChildProfileScreen(
                localId = localId,
                onBack = { navController.popBackStack() },
                onEdit = { navController.navigate(Routes.childEdit(localId)) },
                onOpenSyncCenter = { navController.navigate(Routes.SYNC_CENTER) },
            )
        }
        composable(Routes.CHILD_EDIT) { entry ->
            val localId = entry.arguments?.getString("localId") ?: return@composable
            ChildEditScreen(
                localId = localId,
                onDone = { navController.popBackStack() },
            )
        }
        composable(Routes.NEW_CHILD) {
            ChildEditScreen(
                localId = null,
                onDone = { savedLocalId ->
                    if (savedLocalId == null) {
                        navController.popBackStack()
                    } else {
                        navController.navigate(Routes.childProfile(savedLocalId)) {
                            popUpTo(Routes.NEW_CHILD) { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                },
            )
        }
        composable(Routes.SYNC_CENTER) {
            SyncCenterScreen(
                onBack = { navController.popBackStack() },
                onOpenConflict = { navController.navigate(Routes.conflict(it)) },
                onSignInRequired = {
                    navController.navigate(Routes.SIGN_IN)
                },
            )
        }
        composable(Routes.CONFLICT) { entry ->
            val opId = entry.arguments?.getString("opId") ?: return@composable
            ConflictScreen(
                opId = opId,
                onDone = { navController.popBackStack() },
            )
        }
    }
}
