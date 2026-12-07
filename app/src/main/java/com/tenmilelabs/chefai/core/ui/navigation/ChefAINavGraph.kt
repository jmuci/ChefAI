package com.tenmilelabs.chefai.core.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Scaffold
import com.tenmilelabs.chefai.core.ui.banner.StatusBanner
import com.tenmilelabs.chefai.core.ui.banner.StatusBannerPlacement
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.tenmilelabs.chefai.auth.ui.UserProfileMenu
import com.tenmilelabs.chefai.auth.ui.message
import com.tenmilelabs.chefai.core.ui.sync.SyncStatusIndicator
import androidx.navigation.NavController
import androidx.navigation.NavDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import kotlinx.coroutines.flow.first
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.NavType
import androidx.navigation.NamedNavArgument
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigation.createGraph
import androidx.window.core.layout.WindowSizeClass
import androidx.navigation.navArgument
import com.tenmilelabs.chefai.BuildConfig
import com.tenmilelabs.chefai.R
import com.tenmilelabs.chefai.auth.ui.LoginScreen
import com.tenmilelabs.chefai.auth.ui.RegisterScreen
import com.tenmilelabs.chefai.auth.ui.forgot.ForgotPasswordScreen
import com.tenmilelabs.chefai.auth.ui.reset.ResetPasswordScreen
import com.tenmilelabs.chefai.core.ui.components.flat.FlatButton
import com.tenmilelabs.chefai.core.ui.components.flat.FlatButtonVariant
import com.tenmilelabs.chefai.core.ui.icons.ChefAIIcons
import com.tenmilelabs.chefai.core.ui.navigation.ChefAITopAppBarWithSubtitle
import com.tenmilelabs.chefai.core.ui.theme.chefColors
import com.tenmilelabs.chefai.home.ui.HomeScreen
import com.tenmilelabs.chefai.home.ui.homeDateSubtitle
import com.tenmilelabs.chefai.household.ui.AcceptInviteScreen
import com.tenmilelabs.chefai.household.ui.HouseholdScreen
import com.tenmilelabs.chefai.mealplans.ui.AddMealRequest
import com.tenmilelabs.chefai.mealplans.ui.MealPlansScreen
import com.tenmilelabs.chefai.mealplans.ui.MealPlansUiState
import com.tenmilelabs.chefai.mealplans.ui.MealPlansViewModel
import com.tenmilelabs.chefai.mealplans.ui.components.MealPlansViewToggle
import com.tenmilelabs.chefai.mealplans.ui.detail.DeleteMealPlanDialog
import com.tenmilelabs.chefai.mealplans.ui.detail.MealPlanDetailScreen
import com.tenmilelabs.chefai.mealplans.ui.detail.MealPlanDetailUiState
import com.tenmilelabs.chefai.mealplans.ui.detail.MealPlanDetailViewModel
import com.tenmilelabs.chefai.mealplans.ui.detail.mealPlanDetailSubtitle
import com.tenmilelabs.chefai.mealplans.ui.create.CreateMealPlanEvent
import com.tenmilelabs.chefai.mealplans.ui.create.CreateMealPlanViewModel
import com.tenmilelabs.chefai.mealplans.ui.create.WizardAdvancedScreen
import com.tenmilelabs.chefai.mealplans.ui.create.WizardBasicsScreen
import com.tenmilelabs.chefai.mealplans.ui.create.WizardPreferencesScreen
import com.tenmilelabs.chefai.mealplans.ui.shoppinglist.ShoppingListScreen
import com.tenmilelabs.chefai.mealplans.ui.shoppinglist.ShoppingListUiState
import com.tenmilelabs.chefai.mealplans.ui.shoppinglist.ShoppingListViewModel
import com.tenmilelabs.chefai.recipes.ui.RecipesScreen
import com.tenmilelabs.chefai.recipes.ui.details.RecipeDetailsScreen
import com.tenmilelabs.chefai.recipes.ui.editor.RecipeEditorScreen
import com.tenmilelabs.chefai.recipes.ui.urlimport.ImportRecipeRoute
import com.tenmilelabs.chefai.recipes.ui.urlimport.browser.BrowserImportRoute
import com.tenmilelabs.chefai.search.ui.SearchScreen
import com.tenmilelabs.chefai.settings.ui.SettingsScreen
import com.tenmilelabs.chefai.developeroptions.ui.DeveloperOptionsScreen
import timber.log.Timber
import java.util.UUID
import kotlinx.coroutines.launch

@Composable
fun ChefAINavGraph(
    modifier: Modifier,
    navController: NavHostController = rememberNavController(),
    navActions: NavigationActions = remember(navController) {
        NavigationActions(navController)
    },
    pendingSharedUrl: String? = null,
    onPendingSharedUrlConsumed: () -> Unit = {},
    pendingInviteToken: String? = null,
    onPendingInviteTokenConsumed: () -> Unit = {},
    pendingResetToken: String? = null,
    onPendingResetTokenConsumed: () -> Unit = {},
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val backPressedDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher

    // A URL shared into the app from another app (e.g. Chrome's share sheet) jumps straight to the
    // import screen, prefilled — regardless of which screen is currently on top.
    LaunchedEffect(pendingSharedUrl) {
        if (pendingSharedUrl != null) {
            navActions.navigateToImportRecipe(prefillUrl = pendingSharedUrl)
            onPendingSharedUrlConsumed()
        }
    }

    // A household invite App Link jumps straight to the accept screen, token already in hand —
    // regardless of which screen is currently on top. Session state (anonymous vs. authenticated,
    // already-in-a-household) is resolved by AcceptInviteViewModel itself once it loads, not here.
    LaunchedEffect(pendingInviteToken) {
        if (pendingInviteToken != null) {
            navActions.navigateToAcceptInvite(pendingInviteToken)
            onPendingInviteTokenConsumed()
        }
    }

    // A password-reset App Link jumps straight to the reset screen, token in hand, whatever screen
    // is on top. The token goes into the route's SavedStateHandle and nowhere else.
    LaunchedEffect(pendingResetToken) {
        if (pendingResetToken != null) {
            // On a cold start this effect runs before the Scaffold has composed the NavHost, so the
            // graph isn't set yet and navigate() throws. The back stack emits once it is.
            navController.currentBackStackEntryFlow.first()
            navActions.navigateToResetPassword(pendingResetToken)
            onPendingResetTokenConsumed()
        }
    }

    // Home is always the start destination (anonymous-first model).
    // Login/Register are available via profile menu or settings.
    val startDestination = AppDestinations.HOME.route
    // Outlives any single destination, so a snackbar raised while leaving a screen isn't cancelled
    // with it.
    val navScope = rememberCoroutineScope()
    val mealPlanDeletedMessage = stringResource(R.string.meal_plan_deleted)

    // Shared by every recipe-details entry point so they all get edit + back navigation wired
    // in the same way; MEAL_PLAN_RECIPE_DETAIL is the only one with extra route args.
    fun NavGraphBuilder.recipeDetailsDestination(
        route: String,
        arguments: List<NamedNavArgument> = emptyList(),
    ) {
        composable(route = route, arguments = arguments) {
            RecipeDetailsScreen(
                snackbarHostState = snackbarHostState,
                onEditClick = { recipeId ->
                    navActions.navigateToEditRecipe(recipeId)
                },
                onNavigateBack = { navController.popBackStack() },
                onRecipeDeleted = { message ->
                    navController.popBackStack()
                    navScope.launch { snackbarHostState.showSnackbar(message) }
                },
                onCreateMealPlan = { recipeId -> navActions.navigateToMealPlanWizard(recipeId) },
            )
        }
    }

    val graph = navController.createGraph(startDestination = startDestination) {
        composable(route = AppDestinations.HOME.route) {
            HomeScreen(
                snackbarHostState = snackbarHostState,
                onRecipeClick = { recipeUuid ->
                    navActions.navigateToHomeRecipeDetail(recipeUuid)
                },
            )
        }
        composable(route = AppDestinations.SEARCH.route) {
            SearchScreen(
                snackbarHostState = snackbarHostState,
                onRecipeClick = { recipeUuid -> navActions.navigateToSearchRecipeDetail(recipeUuid) },
            )
        }
        composable(route = AppDestinations.RECIPES.route) {
            RecipesScreen(
                snackbarHostState = snackbarHostState,
                onRecipeCardClick = { recipeUid ->
                    navActions.navigateToRecipeDetail(recipeUid)
                }
            )
        }
        composable(route = AppDestinations.MEAL_PLANS.route) { backStackEntry ->
            // The add-meal hand-off lives in *this entry's* handle, not the ViewModel's — the two
            // are different instances. See AddMealRequest.
            val tabHandle = backStackEntry.savedStateHandle
            val resources = LocalResources.current
            MealPlansScreen(
                snackbarHostState = snackbarHostState,
                // A recipe picked for a date seeds a new plan rather than becoming a one-meal plan:
                // the wizard starts on that date with the recipe on its first day.
                onRecipeForDate = { date, slot, recipeId ->
                    navActions.navigateToMealPlanWizard(includeRecipeId = recipeId, includeSlot = slot, startDate = date)
                },
                // The importer, not the bare editor: it covers both "paste a URL" and "type it in"
                // (its manual-entry fallback), and either way ends in the editor's create mode.
                onNewRecipe = { date, slot ->
                    AddMealRequest.begin(tabHandle, date, slot)
                    navActions.navigateToImportRecipe()
                },
                onTabResumed = { AddMealRequest.cancel(tabHandle) },
                // The week view's rows are meals, not plans, so a tap opens the recipe on the
                // plan-scoped route — which carries the day and slot the cooked toggle acts on.
                onMealClick = { meal ->
                    navActions.navigateToMealPlanRecipeDetail(meal.recipeId, meal.dayId, meal.slot)
                },
                onShoppingListClick = { planId ->
                    navActions.navigateToMealPlanShoppingList(planId)
                },
                onPlanClick = { planId -> navActions.navigateToMealPlanDetail(planId) },
                // On navScope: the tab is covered by the detail screen the moment it opens.
                onPlanRepeated = { overlappingPlanName ->
                    navScope.launch {
                        overlappingPlanName?.let {
                            snackbarHostState.showSnackbar(resources.getString(R.string.meal_plan_overlap_notice, it))
                        }
                        snackbarHostState.showSnackbar(resources.getString(R.string.saved_plan_repeated))
                    }
                },
            )
        }
        composable(route = AppDestinations.MEAL_PLAN_DETAIL.route) { backStackEntry ->
            val planIdArg = backStackEntry.arguments?.getString(AppDestinationArgs.MEAL_PLAN_ID_ARG)
            MealPlanDetailScreen(
                onMealClick = { meal ->
                    navActions.navigateToMealPlanRecipeDetail(meal.recipeId, meal.dayId, meal.slot)
                },
                onShoppingListClick = {
                    planIdArg?.let { navActions.navigateToMealPlanShoppingList(UUID.fromString(it)) }
                },
                onDeleted = {
                    navController.popBackStack()
                    // navScope, not the screen's: this screen leaves composition on the pop, which
                    // would cancel a snackbar it launched.
                    navScope.launch {
                        snackbarHostState.showSnackbar(mealPlanDeletedMessage)
                    }
                },
                snackbarHostState = snackbarHostState,
            )
        }
        composable(route = AppDestinations.MEAL_PLAN_SHOPPING_LIST.route) {
            ShoppingListScreen(snackbarHostState = snackbarHostState)
        }
        recipeDetailsDestination(
            route = AppDestinations.MEAL_PLAN_RECIPE_DETAIL.route,
            arguments = listOf(
                navArgument(AppDestinationArgs.MEAL_PLAN_DAY_ID_ARG) { type = NavType.StringType },
                navArgument(AppDestinationArgs.MEAL_PLAN_SLOT_ARG) { type = NavType.StringType },
            ),
        )
        recipeDetailsDestination(route = AppDestinations.SEARCH_RECIPE_DETAIL.route)
        recipeDetailsDestination(route = AppDestinations.HOME_RECIPE_DETAIL.route)
        navigation(
            startDestination = ScreenBaseRoutes.MEAL_PLAN_WIZARD_BASICS,
            route = ScreenBaseRoutes.MEAL_PLAN_WIZARD_GRAPH,
            arguments = listOf(
                navArgument(AppDestinationArgs.RECIPE_ID_ARG) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument(AppDestinationArgs.WEEK_START_ARG) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument(AppDestinationArgs.START_DATE_ARG) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument(AppDestinationArgs.MEAL_PLAN_SLOT_ARG) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
            ),
        ) {
            composable(ScreenBaseRoutes.MEAL_PLAN_WIZARD_BASICS) { entry ->
                val parentEntry = remember(entry) {
                    navController.getBackStackEntry(ScreenBaseRoutes.MEAL_PLAN_WIZARD_GRAPH)
                }
                val wizardViewModel: CreateMealPlanViewModel = hiltViewModel(parentEntry)
                WizardBasicsScreen(
                    viewModel = wizardViewModel,
                    onNext = {
                        navController.navigate(ScreenBaseRoutes.MEAL_PLAN_WIZARD_PREFERENCES)
                    },
                    onBack = { navController.popBackStack() },
                )
            }
            composable(ScreenBaseRoutes.MEAL_PLAN_WIZARD_PREFERENCES) { entry ->
                val parentEntry = remember(entry) {
                    navController.getBackStackEntry(ScreenBaseRoutes.MEAL_PLAN_WIZARD_GRAPH)
                }
                val wizardViewModel: CreateMealPlanViewModel = hiltViewModel(parentEntry)
                WizardPreferencesScreen(
                    viewModel = wizardViewModel,
                    onNext = {
                        navController.navigate(ScreenBaseRoutes.MEAL_PLAN_WIZARD_ADVANCED)
                    },
                    onBack = { navController.popBackStack() },
                )
            }
            composable(ScreenBaseRoutes.MEAL_PLAN_WIZARD_ADVANCED) { entry ->
                val parentEntry = remember(entry) {
                    navController.getBackStackEntry(ScreenBaseRoutes.MEAL_PLAN_WIZARD_GRAPH)
                }
                val wizardViewModel: CreateMealPlanViewModel = hiltViewModel(parentEntry)
                val resources = LocalResources.current

                // Non-blocking: the plan is created either way and the week view shows both. On
                // navScope because this destination is popped by the navigation just before it.
                fun noteCreated(planName: String?, savedPlanFailed: Boolean) {
                    val messages = listOfNotNull(
                        planName?.let { resources.getString(R.string.meal_plan_overlap_notice, it) },
                        if (savedPlanFailed) resources.getString(R.string.saved_plan_save_failed) else null,
                    )
                    if (messages.isEmpty()) return
                    // One after the other: showSnackbar suspends until each is dismissed.
                    navScope.launch { messages.forEach { snackbarHostState.showSnackbar(it) } }
                }

                LaunchedEffect(Unit) {
                    wizardViewModel.uiEvents.collect { event ->
                        when (event) {
                            is CreateMealPlanEvent.MealPlanReady -> {
                                // Generation succeeded — go straight to the detail screen
                                navActions.navigateToCreatedMealPlan(event.mealPlanId)
                                noteCreated(event.overlappingPlanName, event.savedPlanFailed)
                            }
                            is CreateMealPlanEvent.MealPlanSavedAsDraft -> {
                                // Offline / BE error — show detail as DRAFT with Generate button
                                navActions.navigateToCreatedMealPlan(event.mealPlanId)
                                noteCreated(event.overlappingPlanName, event.savedPlanFailed)
                            }
                            is CreateMealPlanEvent.ShowError -> {
                                snackbarHostState.showSnackbar(resources.getString(event.message))
                            }
                        }
                    }
                }

                WizardAdvancedScreen(
                    viewModel = wizardViewModel,
                    onDone = { /* handled by event collection above */ },
                    onBack = { navController.popBackStack() },
                )
            }
        }
        recipeDetailsDestination(route = AppDestinations.RECIPE_DETAILS.route)
        composable(
            route = AppDestinations.RECIPE_EDITOR.route,
            arguments = listOf(
                navArgument(AppDestinationArgs.RECIPE_ID_ARG) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument(AppDestinationArgs.DRAFT_ID_ARG) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
            ),
        ) {
            RecipeEditorScreen(
                onNavigateBack = { navController.popBackStack() },
                snackbarHostState = snackbarHostState,
                onRecipeSaved = { saved ->
                    // A recipe created on the way from "+ Add meal" seeds a plan starting that date.
                    if (!saved.isNew || !navController.finishAddMeal(navActions, saved.recipeId)) {
                        navController.popBackStack()
                    }
                },
                onRecipeDeleted = {
                    navController.popBackStack()
                    // Edit mode is only reachable from a recipe details screen; landing back on it
                    // would show "Recipe not found" for the recipe just deleted.
                    if (navController.currentBackStackEntry?.destination?.route in recipeDetailRoutes) {
                        navController.popBackStack()
                    }
                },
            )
        }
        composable(
            route = AppDestinations.IMPORT_RECIPE.route,
            arguments = listOf(
                navArgument(AppDestinationArgs.PREFILL_URL_ARG) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
            ),
        ) {
            ImportRecipeRoute(
                onNavigateToEditorWithDraft = { draftId -> navActions.navigateToEditorWithDraft(draftId) },
                onNavigateToBrowserImport = { url -> navActions.navigateToBrowserImport(url) },
                onNavigateToManualEditor = { navActions.navigateToCreateRecipe() },
                onNavigateBack = { navController.popBackStack() },
            )
        }
        composable(
            route = AppDestinations.IMPORT_RECIPE_BROWSER.route,
            arguments = listOf(navArgument(AppDestinationArgs.IMPORT_URL_ARG) { type = NavType.StringType }),
        ) {
            BrowserImportRoute(
                onNavigateToEditorWithDraft = { draftId -> navActions.navigateToEditorWithDraft(draftId) },
                onNavigateToManualEditor = { navActions.navigateToCreateRecipe() },
                onNavigateBack = { navController.popBackStack() },
            )
        }
        composable(route = AppDestinations.SETTINGS.route) {
            SettingsScreen(
                onNavigateToDeveloperOptions = if (BuildConfig.DEBUG) {
                    { navActions.navigateToDeveloperOptions() }
                } else {
                    null
                },
                // Same destination as signing out from the profile menu.
                onAccountDeleted = { navActions.navigateToHome() },
            )
        }
        if (BuildConfig.DEBUG) {
            composable(route = AppDestinations.DEVELOPER_OPTIONS.route) {
                DeveloperOptionsScreen()
            }
        }
        composable(route = AppDestinations.HOUSEHOLD.route) {
            HouseholdScreen(
                snackbarHostState = snackbarHostState,
                onNavigateBack = { navController.popBackStack() },
                onEnterInviteCode = { navActions.navigateToAcceptInvite() },
            )
        }
        composable(
            route = AppDestinations.ACCEPT_INVITE.route,
            arguments = listOf(
                navArgument(AppDestinationArgs.INVITE_TOKEN_ARG) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            ),
        ) {
            AcceptInviteScreen(
                // Entry point varies — HouseholdScreen's own "enter a code" CTA (Household already
                // on the stack underneath) or an App Link, which can land here from anywhere,
                // including a cold start with nothing but Home beneath it. popUpTo(HOME) collapses
                // either case to a clean Home -> Household stack rather than accumulating a
                // duplicate Household entry when one was already there.
                onNavigateToHousehold = {
                    navController.navigate(ScreenBaseRoutes.HOUSEHOLD) {
                        popUpTo(AppDestinations.HOME.route)
                        launchSingleTop = true
                    }
                },
                onNavigateToLogin = { navActions.navigateToLogin() },
                onNavigateToRegister = { navActions.navigateToRegister() },
                onClose = {
                    backPressedDispatcher?.onBackPressed() ?: navController.popBackStack()
                },
            )
        }
        composable(route = AppDestinations.LOGIN.route) {
            LoginScreen(
                snackbarHostState = snackbarHostState,
                onNavigateToHome = { navActions.navigateToHome() },
                onNavigateToRegister = { navActions.navigateToRegister() },
                onNavigateToAcceptInvite = { token -> navActions.navigateToAcceptInvite(token) },
                onNavigateToForgotPassword = { email -> navActions.navigateToForgotPassword(email) },
                onNavigateBack = { navController.popBackStack() },
                onNavigateToDeveloperOptions = if (BuildConfig.DEBUG) {
                    { navActions.navigateToDeveloperOptions() }
                } else {
                    null
                },
            )
        }
        composable(
            route = AppDestinations.FORGOT_PASSWORD.route,
            arguments = listOf(
                navArgument(AppDestinationArgs.EMAIL_ARG) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            ),
        ) {
            ForgotPasswordScreen(
                onNavigateToLogin = { navActions.navigateToLoginAfterPasswordReset() },
                onNavigateBack = { navController.popBackStack() },
            )
        }
        composable(
            route = AppDestinations.RESET_PASSWORD.route,
            arguments = listOf(navArgument(AppDestinationArgs.RESET_TOKEN_ARG) { type = NavType.StringType }),
        ) {
            ResetPasswordScreen(
                onNavigateToForgotPassword = { navActions.navigateToForgotPasswordFromResetLink() },
                onNavigateToLogin = { navActions.navigateToLoginAfterPasswordReset() },
                onNavigateBack = { navController.popBackStack() },
            )
        }
        composable(route = AppDestinations.REGISTER.route) {
            RegisterScreen(
                snackbarHostState = snackbarHostState,
                onNavigateToHome = { navActions.navigateToHome() },
                onNavigateToLogin = { navActions.navigateToLogin() },
                onNavigateToAcceptInvite = { token -> navActions.navigateToAcceptInvite(token) },
                onNavigateBack = { navController.popBackStack() },
            )
        }
    }

    val isExpanded = currentWindowAdaptiveInfo()
        .windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)

    var titleRes by rememberSaveable { mutableIntStateOf(R.string.app_name) }
    var isTopLevelDestination by rememberSaveable { mutableStateOf(false) }
    var currentRoute by rememberSaveable { mutableStateOf(startDestination) }

    // Observed, so the header and FAB recompose once the back stack is restored after a
    // configuration change or process death. A plain navController.currentBackStackEntry read is
    // null on that first composition and nothing re-reads it (QA F5: the Meal Plans header, plan
    // detail and shopping list bars vanished after a rotation or a theme change). Only an entry for
    // currentRoute is used, so a hoisted view model never binds to another screen's entry mid-transition.
    val currentEntry by navController.currentBackStackEntryAsState()
    val currentRouteEntry = currentEntry?.takeIf { it.destination.route == currentRoute }

    // The wizard draws its own header (WizardHeader — X, "New plan", step progress) and its own
    // bottom nav exclusion below, so the Scaffold's generic bar would just duplicate it.
    val wizardRoutes = remember {
        setOf(
            ScreenBaseRoutes.MEAL_PLAN_WIZARD_BASICS,
            ScreenBaseRoutes.MEAL_PLAN_WIZARD_PREFERENCES,
            ScreenBaseRoutes.MEAL_PLAN_WIZARD_ADVANCED,
        )
    }

    @Suppress("ASSIGNED_BUT_NEVER_ACCESSED_VARIABLE")
    var isFabMenuExpanded by rememberSaveable { mutableStateOf(false) }

    // Handle back press to collapse FAB menu
    BackHandler(enabled = isFabMenuExpanded) {
        isFabMenuExpanded = false
    }

    // Add destination listener only once and properly dispose of it
    DisposableEffect(navController) {
        val listener =
            NavController.OnDestinationChangedListener { _: NavController, destination: NavDestination, _ ->
                val newRoute = destination.route ?: AppDestinations.HOME.route

                titleRes = if (destination.route in wizardRoutes) {
                    R.string.app_dest_title_meal_plan_wizard
                } else {
                    AppDestinations.entries
                        .filter { it.route == destination.route }
                        .map { it.title }.firstOrNull() ?: R.string.app_name
                }

                isTopLevelDestination =
                    TopLevelDestination.entries.any { it.appDestination.route == destination.route }

                // Only collapse menu and update route if the route actually changed
                if (currentRoute != newRoute) {
                    Timber.d( "Route changed from $currentRoute to $newRoute")
                    currentRoute = newRoute
                    isFabMenuExpanded = false
                }
            }

        navController.addOnDestinationChangedListener(listener)

        onDispose {
            navController.removeOnDestinationChangedListener(listener)
        }
    }

    Box(modifier) {
        Scaffold(
            Modifier.fillMaxSize(),
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                // Don't show the generic Back bar on login, register, the wizard's own-header
                // screens, accept-invite, the import/editor screens, or a recipe's details —
                // accept-invite draws its own close (X) header (screen 12's "you came *to* this screen
                // and will leave without a trail" shape rather than Back), the import and editor
                // screens do the same (Close X, plus the editor's Draft tag), and recipe details (05)
                // draws its back arrow overlaid on its full-bleed hero image instead, which a generic
                // bar above it would duplicate.
                if (currentRoute != AppDestinations.LOGIN.route &&
                    currentRoute != AppDestinations.REGISTER.route &&
                    currentRoute != AppDestinations.ACCEPT_INVITE.route &&
                    currentRoute != AppDestinations.FORGOT_PASSWORD.route &&
                    currentRoute != AppDestinations.RESET_PASSWORD.route &&
                    currentRoute !in recipeDetailRoutes &&
                    currentRoute !in ownHeaderRoutes &&
                    currentRoute !in wizardRoutes
                ) {
                    val navigation = if (!isTopLevelDestination) {
                        ChefAINavigation.Back {
                            // Route through the system back dispatcher rather than
                            // popping directly, so screens with their own BackHandler
                            // (e.g. RecipeEditorScreen's unsaved-changes check) get a
                            // chance to intercept before the back stack is popped.
                            backPressedDispatcher?.onBackPressed()
                                ?: navController.popBackStack()
                        }
                    } else {
                        ChefAINavigation.None
                    }
                    val profileMenu: @Composable () -> Unit = {
                        val resources = LocalResources.current
                        UserProfileMenu(
                            // Detail screens (meal plan, shopping list, household) are keyed by id, not
                            // by session, so they would keep rendering the departed account's data
                            // for the new guest. Clear the whole back stack down to Home.
                            onLogout = { notice ->
                                navActions.navigateToHome()
                                notice?.let {
                                    navScope.launch { snackbarHostState.showSnackbar(it.message(resources)) }
                                }
                            },
                            onLogin = { navActions.navigateToLogin() },
                            onSettings = { navActions.navigateToSettings() },
                            onHousehold = { navActions.navigateToHousehold() },
                            onMessage = { message ->
                                navScope.launch { snackbarHostState.showSnackbar(resources.getString(message)) }
                            },
                        )
                    }
                    val trailingActions: @Composable RowScope.() -> Unit = {
                        // Sync status indicator (hidden when idle)
                        SyncStatusIndicator()
                        // User profile menu on the right side
                        profileMenu()
                    }

                    when (currentRoute) {
                        AppDestinations.HOME.route -> {
                            // App-name wordmark + today's date (01) — the one other screen using
                            // ChefAITopAppBarWithSubtitle, alongside meal-plan detail below. The app
                            // name, not titleRes ("Home"): the design shows the wordmark here, not a
                            // screen title.
                            ChefAITopAppBarWithSubtitle(
                                title = stringResource(R.string.app_name),
                                subtitle = homeDateSubtitle(),
                                navigation = navigation,
                                // Home is the paneled screen: the header continues the page its
                                // panels sit on rather than the plain ground.
                                containerColor = MaterialTheme.chefColors.panelGround,
                                actions = trailingActions,
                            )
                        }
                        AppDestinations.MEAL_PLANS.route -> {
                            // The Week / Plans toggle lives in the header, so the tab's view model is
                            // hoisted here the same way the plan detail's is.
                            currentRouteEntry?.let { entry ->
                                val weekViewModel: MealPlansViewModel = hiltViewModel(entry)
                                val viewMode by weekViewModel.viewMode.collectAsStateWithLifecycle()
                                ChefAITopAppBar(
                                    title = stringResource(titleRes),
                                    navigation = navigation,
                                    actions = {
                                        MealPlansViewToggle(
                                            mode = viewMode,
                                            onModeChange = weekViewModel::onViewModeChange,
                                        )
                                        trailingActions()
                                    },
                                )
                            }
                        }
                        AppDestinations.MEAL_PLAN_DETAIL.route -> {
                            // The plan's name/date-range/sharing subtitle (16) needs the same state the
                            // print action already reads here, so both come from one hoisted view model.
                            currentRouteEntry?.let { entry ->
                                val detailViewModel: MealPlanDetailViewModel = hiltViewModel(entry)
                                val detailState by detailViewModel.uiState.collectAsStateWithLifecycle()
                                val success = detailState as? MealPlanDetailUiState.Success
                                var showDeleteConfirm by rememberSaveable { mutableStateOf(false) }
                                if (showDeleteConfirm) {
                                    DeleteMealPlanDialog(
                                        onConfirm = {
                                            showDeleteConfirm = false
                                            detailViewModel.onDeleteConfirmed()
                                        },
                                        onDismiss = { showDeleteConfirm = false },
                                    )
                                }
                                ChefAITopAppBarWithSubtitle(
                                    title = success?.mealPlan?.name ?: stringResource(titleRes),
                                    subtitle = success?.let {
                                        mealPlanDetailSubtitle(it.mealPlan, it.ownerDisplayName)
                                    }.orEmpty(),
                                    navigation = navigation,
                                    actions = {
                                        if ((success?.totalCount ?: 0) > 0) {
                                            IconButton(onClick = { detailViewModel.onPrintClick() }) {
                                                Icon(
                                                    painter = painterResource(ChefAIIcons.Printer),
                                                    contentDescription = stringResource(R.string.meal_plan_print),
                                                )
                                            }
                                        }
                                        // Replaces the sync indicator here: deleting a plan is the
                                        // action this screen needs, and the sync state is not.
                                        if (success != null) {
                                            IconButton(onClick = { showDeleteConfirm = true }) {
                                                Icon(
                                                    painter = painterResource(ChefAIIcons.Trash),
                                                    contentDescription = stringResource(R.string.meal_plan_delete),
                                                )
                                            }
                                        }
                                        profileMenu()
                                    },
                                )
                            }
                        }
                        AppDestinations.MEAL_PLAN_SHOPPING_LIST.route -> {
                            currentRouteEntry?.let { entry ->
                                val listViewModel: ShoppingListViewModel = hiltViewModel(entry)
                                val listState by listViewModel.uiState.collectAsStateWithLifecycle()
                                val checkedCount = (listState as? ShoppingListUiState.Success)
                                    ?.list?.checkedCount ?: 0
                                ChefAITopAppBar(
                                    title = stringResource(titleRes),
                                    navigation = navigation,
                                    actions = {
                                        if (checkedCount > 0) {
                                            FlatButton(
                                                text = stringResource(R.string.shopping_list_uncheck_all),
                                                onClick = { listViewModel.onUncheckAll() },
                                                variant = FlatButtonVariant.Ghost,
                                            )
                                        }
                                        trailingActions()
                                    },
                                )
                            }
                        }
                        else -> {
                            ChefAITopAppBar(
                                title = stringResource(titleRes),
                                navigation = navigation,
                                containerColor = if (currentRoute in paneledRoutes) {
                                    MaterialTheme.chefColors.panelGround
                                } else {
                                    MaterialTheme.colorScheme.background
                                },
                                actions = trailingActions,
                            )
                        }
                    }
                }
            },
            bottomBar = {
                val hideNav = currentRoute == AppDestinations.LOGIN.route ||
                    currentRoute == AppDestinations.REGISTER.route ||
                    currentRoute == AppDestinations.IMPORT_RECIPE.route ||
                    currentRoute == AppDestinations.ACCEPT_INVITE.route ||
                    currentRoute == AppDestinations.FORGOT_PASSWORD.route ||
                    currentRoute == AppDestinations.RESET_PASSWORD.route ||
                    currentRoute in wizardRoutes
                val showBottomNav = !hideNav && !isExpanded
                // The status banner rides on top of the bottom nav, in the same slot, so it surfaces
                // from behind the bar and the Scaffold pads the content clear of both.
                Column {
                    StatusBanner(
                        placement = StatusBannerPlacement.BOTTOM,
                        insetForNavigationBar = !showBottomNav,
                    )
                    if (showBottomNav) {
                        BottomNavigationBar(navController)
                    }
                }
            },
            floatingActionButton = {
                when (currentRoute) {
                    AppDestinations.RECIPES.route -> {
                        FloatingActionButtonMenu(
                            expanded = isFabMenuExpanded,
                            onExpandedChange = {
                                isFabMenuExpanded = !isFabMenuExpanded
                            },
                            onCreateRecipeClick = {
                                isFabMenuExpanded = false
                                navActions.navigateToCreateRecipe()
                            },
                            onImportRecipeClick = {
                                isFabMenuExpanded = false
                                navActions.navigateToImportRecipe()
                            }
                        )
                    }
                    AppDestinations.MEAL_PLANS.route -> {
                        val weekViewModel: MealPlansViewModel? = currentRouteEntry?.let { hiltViewModel(it) }
                        FloatingActionButton(
                            onClick = {
                                navActions.navigateToMealPlanWizard(weekStart = weekViewModel?.browsedWeekStart())
                            },
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Create meal plan",
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            val hideNav = currentRoute == AppDestinations.LOGIN.route ||
                currentRoute == AppDestinations.REGISTER.route ||
                currentRoute == AppDestinations.IMPORT_RECIPE.route ||
                currentRoute == AppDestinations.ACCEPT_INVITE.route ||
                currentRoute == AppDestinations.FORGOT_PASSWORD.route ||
                currentRoute == AppDestinations.RESET_PASSWORD.route ||
                currentRoute in wizardRoutes

            // Consumed as well as applied, so a screen's own imePadding() only adds the part of
            // the keyboard that overlaps past the bottom bar instead of the whole keyboard height.
            Row(modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding)) {
                if (isExpanded && !hideNav) {
                    NavigationRailBar(navController)
                }
                NavHost(
                    navController = navController,
                    graph = graph,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Outside the Scaffold, so it can drop down over the top bar and fill in behind the status bar.
        StatusBanner(
            placement = StatusBannerPlacement.TOP,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }

}



// Preview not available - ChefAINavGraph requires SessionManager injection from Hilt
// which can't be easily mocked in Composable previews

/**
 * Screens converted to panels (docs/design/modernist.md § 3.1) whose header is the plain
 * [ChefAITopAppBar]: it takes `chefColors.panelGround` so it continues the page behind the panels.
 * Home sets the same color on its own header. Grows as screens convert.
 */
private val paneledRoutes = setOf(
    AppDestinations.SEARCH.route,
)

/**
 * Routes whose screen draws its own header (a Close X rather than the generic Back bar), so the
 * Scaffold's [ChefAITopAppBar] is suppressed for them — same treatment as [wizardRoutes] and
 * accept-invite. Each screen owns its bar: `ImportRecipeScreen`, `BrowserImportScreen` and
 * `RecipeEditorScreen` all start with a `ChefAITopAppBar*` of their own.
 */
private val ownHeaderRoutes = setOf(
    AppDestinations.IMPORT_RECIPE.route,
    AppDestinations.IMPORT_RECIPE_BROWSER.route,
    AppDestinations.RECIPE_EDITOR.route,
)

/** Every route that shows a recipe's details screen (it draws its own back arrow over the hero). */
private val recipeDetailRoutes = setOf(
    AppDestinations.RECIPE_DETAILS.route,
    AppDestinations.HOME_RECIPE_DETAIL.route,
    AppDestinations.SEARCH_RECIPE_DETAIL.route,
    AppDestinations.MEAL_PLAN_RECIPE_DETAIL.route,
)

/**
 * Finishes a Meal Plans "+ Add meal → Add a New Recipe": pops back to the tab, then opens the
 * meal-plan wizard starting on the requested date with [recipeId] on its first day — the same
 * place a saved recipe picked in the sheet goes.
 *
 * @return `false` when the tab has no request waiting (the editor was opened some other way, or
 *   the user backed out earlier), in which case nothing was changed and the caller navigates as
 *   it normally would.
 */
private fun NavController.finishAddMeal(navActions: NavigationActions, recipeId: UUID): Boolean {
    val tab = runCatching { getBackStackEntry(AppDestinations.MEAL_PLANS.route) }.getOrNull() ?: return false
    val request = AddMealRequest.take(tab.savedStateHandle) ?: return false
    popBackStack(AppDestinations.MEAL_PLANS.route, inclusive = false)
    navActions.navigateToMealPlanWizard(includeRecipeId = recipeId, includeSlot = request.slot, startDate = request.date)
    return true
}
