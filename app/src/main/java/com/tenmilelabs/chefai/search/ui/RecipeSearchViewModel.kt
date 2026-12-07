package com.tenmilelabs.chefai.search.ui

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import coil3.request.ImageRequest
import com.tenmilelabs.chefai.R
import com.tenmilelabs.chefai.auth.domain.SessionManager
import com.tenmilelabs.chefai.auth.domain.model.UserSession
import com.tenmilelabs.chefai.collections.domain.model.BookmarkUpdate
import com.tenmilelabs.chefai.collections.domain.model.RecipeBookmark
import com.tenmilelabs.chefai.collections.domain.model.createsBookmark
import com.tenmilelabs.chefai.collections.domain.repository.CollectionsRepository
import com.tenmilelabs.chefai.core.data.sync.SyncScheduler
import com.tenmilelabs.chefai.core.domain.model.RecipePreview
import com.tenmilelabs.chefai.core.ui.recipeImageModel
import com.tenmilelabs.chefai.core.util.WhileUiSubscribed
import com.tenmilelabs.chefai.recipes.domain.repository.RecipeFetchResult
import com.tenmilelabs.chefai.recipes.domain.repository.RecipesRepository
import com.tenmilelabs.chefai.search.domain.repository.RecipeSearchOutcome
import com.tenmilelabs.chefai.search.domain.repository.RecipeSearchRepository
import com.tenmilelabs.chefai.search.domain.repository.RecipeSearchSource
import com.tenmilelabs.chefai.search.ui.model.SearchCategory
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject

private const val SEARCH_DEBOUNCE_MILLIS = 300L
private const val MIN_QUERY_LENGTH = 3

/** Server pages scanned to fill one filtered page before giving up and showing what we have. */
private const val MAX_FILTER_PAGE_SCANS = 5

/** A text query plus an optional time cap; the cap is applied client-side after the server responds. */
private data class SearchRequest(val query: String, val maxTotalMinutes: Int?)

/** [RecipeSearchOutcome] after the time cap, with how many server rows were consumed (the next offset). */
private data class FilteredPage(val outcome: RecipeSearchOutcome, val consumed: Int)

/** UI state for the Home search overlay. */
sealed interface SearchUiState {
    data object Idle : SearchUiState
    data object Searching : SearchUiState
    data class Results(
        val items: List<RecipePreview>,
        /** The user's bookmarks keyed by recipe id; a result missing from it isn't bookmarked. */
        val bookmarks: Map<UUID, RecipeBookmark> = emptyMap(),
        /** True when [items] came from the on-device fallback, not the server — see [RecipeSearchSource]. */
        val isOffline: Boolean,
        /** The server has more pages for this query; scrolling to the end should request one. */
        val hasMore: Boolean = false,
        val isLoadingMore: Boolean = false,
    ) : SearchUiState
    data object Empty : SearchUiState
    data class Error(val messageRes: Int) : SearchUiState
}

/** One-time events for the Home search overlay. */
sealed interface SearchUiEvent {
    data class ShowSnackbar(val messageRes: Int) : SearchUiEvent
}

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class RecipeSearchViewModel @Inject constructor(
    private val recipeSearchRepository: RecipeSearchRepository,
    private val recipesRepository: RecipesRepository,
    private val collectionsRepository: CollectionsRepository,
    private val sessionManager: SessionManager,
    private val syncScheduler: SyncScheduler,
    private val imageLoader: ImageLoader,
    @param:ApplicationContext private val appContext: Context,
) : ViewModel() {

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    /** Set by a browse category (e.g. Quick & easy); cleared as soon as the user types their own query. */
    private val _maxTotalMinutes = MutableStateFlow<Int?>(null)

    // A Channel, not a replaying SharedFlow: replay = 1 re-delivered the last snackbar every time
    // the screen re-subscribed (back navigation, rotation, tab switch).
    private val _uiEvent = Channel<SearchUiEvent>(Channel.BUFFERED)
    val uiEvents: Flow<SearchUiEvent> = _uiEvent.receiveAsFlow()

    /**
     * One-shot, not replayed — a stale navigation event replaying into a freshly recomposed
     * collector would silently re-navigate the user to a recipe they already backed out of.
     */
    private val _navigateToRecipe = Channel<UUID>(Channel.BUFFERED)
    val navigateToRecipe: Flow<UUID> = _navigateToRecipe.receiveAsFlow()

    // Conflated: a burst of scroll callbacks near the end of the list asks for one page, not many.
    private val _loadMoreRequests = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    private val _bookmarks: Flow<Map<UUID, RecipeBookmark>> = sessionManager.userSession
        .flatMapLatest { session ->
            when (session) {
                is UserSession.Loading -> flowOf(emptyMap())
                is UserSession.Anonymous -> collectionsRepository.observeBookmarks(session.localUserId)
                is UserSession.Authenticated -> collectionsRepository.observeBookmarks(session.user.uuid)
            }
        }

    private val _searchResult: Flow<SearchUiState> = combine(_query, _maxTotalMinutes, ::Pair)
        .debounce(SEARCH_DEBOUNCE_MILLIS)
        .map { (query, max) -> SearchRequest(query.trim(), max) }
        .distinctUntilChanged()
        .flatMapLatest<_, SearchUiState> { request ->
            val trimmed = request.query
            if (trimmed.isSymbolsOnly()) {
                // Nothing searchable is left, so this can match no recipe — say so, the same way
                // a longer symbol run (`%25%25`) already ends up, rather than leaving the expanded
                // bar blank (QA 2026-12-05 F15). Checked before the length gate so `_` and `%`
                // behave like `%%%`.
                flowOf(SearchUiState.Empty)
            } else if (trimmed.length < MIN_QUERY_LENGTH) {
                flowOf(SearchUiState.Idle)
            } else {
                flow {
                    emit(SearchUiState.Searching)
                    val first = runSearch(request)
                    emit(first.state)
                    if (first.state is SearchUiState.Results) {
                        emitLoadedPages(request, first.state, first.consumed)
                    }
                }.catch { e ->
                    // Caught per query, inside flatMapLatest: a catch on the outer flow would
                    // complete it, and search would stop reacting to typing until the ViewModel
                    // was re-created.
                    if (e is CancellationException) throw e
                    Timber.e(e, "Search failed")
                    emit(SearchUiState.Error(R.string.search_error))
                }
            }
        }

    val uiState: StateFlow<SearchUiState> = combine(_searchResult, _bookmarks) { result, bookmarks ->
        if (result is SearchUiState.Results) result.copy(bookmarks = bookmarks) else result
    }.stateIn(
        scope = viewModelScope,
        started = WhileUiSubscribed,
        initialValue = SearchUiState.Idle,
    )

    private data class FirstPage(val state: SearchUiState, val consumed: Int)

    private suspend fun runSearch(request: SearchRequest): FirstPage {
        val page = fetchFiltered(request, offset = 0)
        val outcome = page.outcome
        prefetchImages(outcome.results)
        val state = if (outcome.results.isEmpty()) {
            // An empty on-device fallback means the server was unreachable, not that nothing
            // matches — "No recipes found" would send the user off retyping a good query.
            if (outcome.source == RecipeSearchSource.LOCAL_FALLBACK) {
                SearchUiState.Error(R.string.search_error)
            } else {
                SearchUiState.Empty
            }
        } else {
            SearchUiState.Results(
                items = outcome.results,
                isOffline = outcome.source == RecipeSearchSource.LOCAL_FALLBACK,
                hasMore = outcome.hasMore,
            )
        }
        return FirstPage(state, page.consumed)
    }

    /**
     * Fetches from [offset] and drops recipes over the request's time cap. The cap is applied here
     * because the backend has no time filter; when a page filters down to nothing but the server has
     * more, the next page is scanned (up to [MAX_FILTER_PAGE_SCANS]) so the list isn't left empty
     * with a spinner-less "no more" state. Recipes with no recorded time can't be shown to be quick,
     * so they are dropped too.
     */
    private suspend fun fetchFiltered(request: SearchRequest, offset: Int): FilteredPage {
        val max = request.maxTotalMinutes
        var consumed = offset
        var scans = 0
        while (true) {
            val outcome = recipeSearchRepository.search(request.query, offset = consumed)
            consumed += outcome.results.size
            if (max == null) return FilteredPage(outcome, consumed)
            val kept = outcome.results.filter {
                val total = it.prepTimeMinutes + it.cookTimeMinutes
                total in 1..max
            }
            scans++
            val exhausted = !outcome.hasMore || outcome.source != RecipeSearchSource.REMOTE
            if (kept.isNotEmpty() || exhausted || scans >= MAX_FILTER_PAGE_SCANS) {
                return FilteredPage(outcome.copy(results = kept), consumed)
            }
        }
    }

    /**
     * Serves [onLoadMore] for one query: each request appends the next page to [initial]. Runs
     * inside the per-query flow, so typing a new query cancels it along with any in-flight page.
     */
    private suspend fun FlowCollector<SearchUiState>.emitLoadedPages(
        request: SearchRequest,
        initial: SearchUiState.Results,
        initialConsumed: Int,
    ) {
        var current = initial
        var consumed = initialConsumed
        _loadMoreRequests.collect {
            if (!current.hasMore) return@collect
            emit(current.copy(isLoadingMore = true))
            current = try {
                val page = fetchFiltered(request, offset = consumed)
                consumed = page.consumed
                val outcome = page.outcome
                prefetchImages(outcome.results)
                val known = current.items.mapTo(HashSet()) { it.uuid }
                current.copy(
                    items = current.items + outcome.results.filter { it.uuid !in known },
                    hasMore = outcome.hasMore && outcome.source == RecipeSearchSource.REMOTE,
                    isLoadingMore = false,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Loading more search results failed")
                _uiEvent.send(SearchUiEvent.ShowSnackbar(R.string.search_error))
                current.copy(isLoadingMore = false)
            }
            emit(current)
        }
    }

    /** Requests the next page of the current query's results; a no-op when there is none. */
    fun onLoadMore() {
        _loadMoreRequests.tryEmit(Unit)
    }

    fun onQueryChanged(newQuery: String) {
        _maxTotalMinutes.value = null
        _query.value = newQuery
    }

    /** Runs a browse category's search, applying its time cap if it has one. */
    fun onCategorySelected(category: SearchCategory) {
        _maxTotalMinutes.value = category.maxTotalMinutes
        _query.value = category.query
    }

    /**
     * [RecipeDetailsScreen] reads only from Room, but a search result may be a recipe this
     * device hasn't pulled yet (see [onBookmarkUpdate]'s doc for why that's real, not just
     * theoretical) — and for an anonymous session, [SyncScheduler.requestImmediateSync] can
     * never fix that (`SyncWorker` skips anonymous sessions entirely). [RecipesRepository.getOrFetchRecipe]
     * closes that gap: Room first, then a one-off anonymous-capable fetch (ChefAI#186).
     * Navigation only fires once the recipe actually exists locally, so [RecipeDetailsScreen]
     * needs no changes — it's correct by construction once this returns.
     */
    fun onRecipeClick(recipeId: UUID) {
        viewModelScope.launch {
            when (recipesRepository.getOrFetchRecipe(recipeId)) {
                is RecipeFetchResult.Found -> _navigateToRecipe.send(recipeId)
                RecipeFetchResult.NotAvailable ->
                    _uiEvent.send(SearchUiEvent.ShowSnackbar(R.string.search_recipe_unavailable))
                RecipeFetchResult.NetworkError -> {
                    // Harmless no-op for an anonymous session; a real retry path for an
                    // authenticated one, since a later full sync could still succeed.
                    syncScheduler.requestImmediateSync()
                    _uiEvent.send(SearchUiEvent.ShowSnackbar(R.string.search_recipe_not_yet_synced))
                }
            }
        }
    }

    /**
     * Sync pull already ships every PUBLIC recipe to every device, so this is rare — only a
     * recipe made public since the device's last pull is missing locally — but search is what
     * makes a not-yet-synced recipe's UUID reachable at all, which nothing else in the app could
     * do before. [BookmarkedRecipeEntity] enforces its FK to [RecipeEntity] at runtime (Room emits
     * `PRAGMA foreign_keys = ON`), so this must be real, not just documented intent. Only the
     * updates that can create a bookmark row ([createsBookmark]) need it; un-starring, removing or
     * toggling go-to act on a bookmark that already exists, so the recipe is local by definition.
     */
    fun onBookmarkUpdate(recipeId: UUID, update: BookmarkUpdate) {
        val userId = when (val session = sessionManager.userSession.value) {
            is UserSession.Anonymous -> session.localUserId
            is UserSession.Authenticated -> session.user.uuid
            is UserSession.Loading -> return
        }
        viewModelScope.launch {
            if (update.createsBookmark) {
                when (recipesRepository.getOrFetchRecipe(recipeId)) {
                    RecipeFetchResult.NotAvailable -> {
                        _uiEvent.send(SearchUiEvent.ShowSnackbar(R.string.search_recipe_unavailable))
                        return@launch
                    }
                    RecipeFetchResult.NetworkError -> {
                        syncScheduler.requestImmediateSync()
                        _uiEvent.send(SearchUiEvent.ShowSnackbar(R.string.search_recipe_not_yet_synced))
                        return@launch
                    }
                    is RecipeFetchResult.Found -> Unit // fall through to bookmarking below
                }
            }
            try {
                collectionsRepository.update(userId, recipeId, update)
                update.snackbarMessage()?.let { _uiEvent.send(SearchUiEvent.ShowSnackbar(it)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SQLiteConstraintException) {
                Timber.w(e, "Bookmark failed for $recipeId — recipe not yet synced")
                _uiEvent.send(SearchUiEvent.ShowSnackbar(R.string.search_recipe_not_yet_synced))
            }
        }
    }

    /** Enqueues Coil prefetch requests so thumbnails are warm in the cache when cards render. */
    private fun prefetchImages(recipes: List<RecipePreview>) {
        recipes.forEach { recipe ->
            val model = recipeImageModel(recipe.localImagePath, recipe.imageUrlThumbnail) ?: return@forEach
            imageLoader.enqueue(ImageRequest.Builder(appContext).data(model).build())
        }
    }
}

/** Non-empty, with no letter or digit in it: `_`, `%`, `!?`. Such a query matches no recipe. */
private fun String.isSymbolsOnly(): Boolean = isNotEmpty() && none(Char::isLetterOrDigit)

/** Confirms a bookmark change made from a result row; the go-to toggle and un-starring show for themselves. */
private fun BookmarkUpdate.snackbarMessage(): Int? = when (this) {
    BookmarkUpdate.Bookmark -> R.string.search_added_to_collection
    BookmarkUpdate.Star -> R.string.search_starred_in_collection
    BookmarkUpdate.Remove -> R.string.search_removed_from_collection
    BookmarkUpdate.Unstar, is BookmarkUpdate.SetGoTo -> null
}
