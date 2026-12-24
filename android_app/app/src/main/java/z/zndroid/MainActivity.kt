package z.zndroid

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import z.zndroid.ui.theme.ZndroidTheme
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.launch
import z.zndroid.sync.owner_of_interacting_with_server.worldResetTick
import z.zndroid.MainPages.NavPage
import z.zndroid.MainPages.RecoveryPage
import z.zndroid.MainPages.SettingsPage
import z.zndroid.MainPages.ViewPage.ViewPage
import z.zndroid.components.MainContainer

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Build and load the shared editor WebView while the nav page is showing, so
        // the renderer start-up is not paid on the first page open. Delayed so it
        // does not hold up the first frame.
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            z.zndroid.markdown_conversion.PageEditorHost.prewarm(applicationContext)
        }, 300)
        setContent {
            ZndroidTheme {
                MainContainer {
                    val navController = rememberNavController()
                    // ResetWorld wiped the data every open page was showing.
                    // Leave it: pop back to the menu, where ViewPage disposes
                    // and its session is closed without flush.
                    val worldResetCount by worldResetTick.collectAsState()
                    LaunchedEffect(worldResetCount) {
                        if (worldResetCount > 0) {
                            navController.popBackStack("nav_page", false)
                        }
                    }
                    androidx.compose.runtime.DisposableEffect(navController) {
                        val open: (String) -> Unit = { pageId ->
                            navController.navigate("view_page/$pageId")
                        }
                        val back: () -> Unit = {
                            navController.popBackStack()
                        }
                        val stateReader = {
                            val entry = navController.currentBackStackEntry
                            val route = entry?.destination?.route ?: ""
                            val pageId = entry?.arguments?.getString("pageId")
                            val depth = navController.currentBackStack.value.size
                            org.json.JSONObject()
                                .put("route", route)
                                .put("page_id", if (pageId != null) pageId else org.json.JSONObject.NULL)
                                .put("depth", depth)
                        }
                        if (BuildConfig.DEBUG) {
                            E2eNavBridge.attach(open, back, stateReader)
                        }
                        onDispose {
                            if (BuildConfig.DEBUG) {
                                E2eNavBridge.detach()
                            }
                        }
                    }

                    NavHost(
                        navController = navController,
                        startDestination = "nav_page",
                        enterTransition = { EnterTransition.None },
                        exitTransition = { ExitTransition.None },
                        popEnterTransition = { EnterTransition.None },
                        popExitTransition = { ExitTransition.None }
                    ) {
                        composable("settings") {
                            val scope = androidx.compose.runtime.rememberCoroutineScope()
                            SettingsPage(
                                onBack = { navController.popBackStack() },
                                onOpenRecovery = { navController.navigate("recovery_page") },
                                onOpenDbInspector = { navController.navigate("db_gui") },
                                onOpenTests = { navController.navigate("test_results") },
                                onOpenImportExport = { navController.navigate("import_export") },
                                onOpenDisabledPages = { navController.navigate("disabled_pages") },
                                onResetWorld = {
                                    scope.launch {
                                        val link = z.zndroid.sync.owner_of_interacting_with_server.currentLink()
                                        if (link == null) {
                                            z.zndroid.components.GlobalPopupManager.showError("reset world failed: not connected")
                                            return@launch
                                        }
                                        try {
                                            link.resetWorld()
                                        } catch (e: Exception) {
                                            z.zndroid.components.GlobalPopupManager.showError("reset world failed: ${e.message ?: e}")
                                        }
                                    }
                                }
                            )
                        }
                        composable("recovery_page") {
                            RecoveryPage(onBack = { navController.popBackStack() })
                        }
                        composable("import_export") {
                            z.zndroid.MainPages.ImportExportPage(onBack = { navController.popBackStack() })
                        }
                        if (BuildConfig.DEBUG) {
                            composable("disabled_pages") {
                                z.zndroid.MainPages.DisabledPagesPage(onBack = { navController.popBackStack() })
                            }
                        }
                        composable("nav_page") {
                            NavPage(
                                onOpenPage = { pageId ->
                                    navController.navigate("view_page/$pageId")
                                },
                                onOpenSettings = {
                                    navController.navigate("settings")
                                },
                                onOpenRecovery = {
                                    navController.navigate("recovery_page")
                                },
                                onOpenSearch = {
                                    navController.navigate("search")
                                }
                            )
                        }
                        composable("search") {
                            z.zndroid.MainPages.SearchPage(
                                onBack = { navController.popBackStack() },
                                onOpenPage = { pageId ->
                                    navController.navigate("view_page/$pageId")
                                }
                            )
                        }
                        if (BuildConfig.DEBUG) {
                            composable("test_results") {
                                z.zndroid.Tests.DevToolsPage(onBack = { navController.popBackStack() })
                            }
                        }
                        composable(
                            route = "view_page/{pageId}",
                            arguments = listOf(navArgument("pageId") { type = NavType.StringType })
                        ) { backStackEntry ->
                            val id = backStackEntry.arguments?.getString("pageId") ?: ""
                            ViewPage(
                                pageId = id,
                                onBack = { navController.popBackStack() },
                                onOpenAdminView = { navController.navigate("admin_view/$id") },
                                onOpenPage = { targetId ->
                                    // A link click in an open page navigates to the
                                    // target, unless it's the current page (a self
                                    // link), which would stack a duplicate entry.
                                    if (targetId.isNotEmpty() && targetId != id) {
                                        navController.navigate("view_page/$targetId")
                                    }
                                }
                            )
                        }
                        if (BuildConfig.DEBUG) {
                            composable(
                                route = "admin_view/{pageId}",
                                arguments = listOf(navArgument("pageId") { type = NavType.StringType })
                            ) { backStackEntry ->
                                val id = backStackEntry.arguments?.getString("pageId") ?: ""
                                z.zndroid.MainPages.ViewPage.AdminViewOfPage(
                                    pageId = id,
                                    onBack = { navController.popBackStack() }
                                )
                            }
                            composable("db_gui") {
                                DbGui(
                                    onInspectTable = { tableName ->
                                        navController.navigate("inspect_table/$tableName")
                                    },
                                    onViewSchema = {
                                        navController.navigate("schema_viewer")
                                    }
                                )
                            }
                            composable("schema_viewer") {
                                SchemaGui(onBack = { navController.popBackStack() })
                            }
                            composable(
                                route = "inspect_table/{tableName}",
                                arguments = listOf(navArgument("tableName") { type = NavType.StringType })
                            ) { backStackEntry ->
                                val tableName = backStackEntry.arguments?.getString("tableName") ?: ""
                                InspectTable(
                                    tableName = tableName,
                                    onBack = { navController.popBackStack() }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
