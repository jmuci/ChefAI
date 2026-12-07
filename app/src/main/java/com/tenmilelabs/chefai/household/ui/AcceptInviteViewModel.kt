package com.tenmilelabs.chefai.household.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tenmilelabs.chefai.auth.data.local.SecurePreferencesInterface
import com.tenmilelabs.chefai.auth.domain.SessionManager
import com.tenmilelabs.chefai.auth.domain.model.UserSession
import com.tenmilelabs.chefai.core.ui.navigation.AppDestinationArgs
import com.tenmilelabs.chefai.household.data.network.HouseholdApiException
import com.tenmilelabs.chefai.household.domain.model.Household
import com.tenmilelabs.chefai.household.domain.model.HouseholdInvitePreview
import com.tenmilelabs.chefai.household.domain.model.HouseholdJoinOutcome
import com.tenmilelabs.chefai.household.domain.repository.HouseholdRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface AcceptInviteUiState {
    /**
     * No token yet — the manual-entry path this screen supports from A6 onward. An App Link
     * (added in A7) always arrives with a token already in hand and skips this state entirely.
     */
    data class EnterCode(val code: String = "") : AcceptInviteUiState
    data object Loading : AcceptInviteUiState
    data class Preview(val preview: HouseholdInvitePreview, val token: String) : AcceptInviteUiState
    data object InvalidOrExpired : AcceptInviteUiState
    data object AlreadyInAHousehold : AcceptInviteUiState

    /**
     * The link is for the household the caller is already in (QA F13) — "You're already in
     * <name>", not "leave your current household first". Like [AlreadyInAHousehold], reached
     * from the preview alone, so the token is never consumed.
     */
    data class AlreadyInThisHousehold(val householdName: String) : AcceptInviteUiState
    data object Joined : AcceptInviteUiState

    /**
     * An anonymous session previewed a valid invite but can't act on it. Explicit, not a silent
     * redirect — the user's anonymous recipes are real data and deserve a beat of visibility
     * before anything happens to them (see ADR-014 §7).
     *
     * The token is persisted via [SecurePreferencesInterface.savePendingInviteToken] just before
     * this state is reached, so Login/Register can resume the join once sign-in completes — see
     * [LoginViewModel][com.tenmilelabs.chefai.auth.ui.LoginViewModel] and
     * [RegisterViewModel][com.tenmilelabs.chefai.auth.ui.RegisterViewModel].
     */
    data object RequiresSignIn : AcceptInviteUiState

    /** A transient failure, not "this invite doesn't work" — see [AcceptInviteViewModel.onRetry]. */
    data class Error(val message: String) : AcceptInviteUiState
}

@HiltViewModel
class AcceptInviteViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val householdRepository: HouseholdRepository,
    private val sessionManager: SessionManager,
    private val securePreferences: SecurePreferencesInterface,
) : ViewModel() {

    private val initialToken: String? = savedStateHandle[AppDestinationArgs.INVITE_TOKEN_ARG]

    private val _uiState = MutableStateFlow<AcceptInviteUiState>(AcceptInviteUiState.EnterCode())
    val uiState: StateFlow<AcceptInviteUiState> = _uiState.asStateFlow()

    init {
        initialToken?.let { loadPreview(it) }
    }

    fun onCodeChanged(code: String) {
        val current = _uiState.value
        if (current is AcceptInviteUiState.EnterCode) {
            _uiState.value = current.copy(code = code)
        }
    }

    fun onSubmitCode() {
        val token = (_uiState.value as? AcceptInviteUiState.EnterCode)?.code?.trim()
        if (token.isNullOrEmpty()) return
        loadPreview(token)
    }

    /** Returns to [AcceptInviteUiState.EnterCode] — the retry action for every non-Preview state. */
    fun onRetry() {
        _uiState.value = AcceptInviteUiState.EnterCode()
    }

    fun onAccept() {
        val current = _uiState.value
        if (current !is AcceptInviteUiState.Preview) return
        viewModelScope.launch {
            _uiState.value = AcceptInviteUiState.Loading
            val outcome = householdRepository.joinWithToken(current.token)
            if (outcome !is HouseholdJoinOutcome.NetworkError) {
                // Any answer from the server settles the token: joined, invalid, or already in a
                // household. Only a network error keeps it, so a crash mid-join resumes on next
                // launch. Left in place, a dead token would reopen this screen after every sign-in.
                securePreferences.clearPendingInviteToken()
            }
            _uiState.value = when (outcome) {
                is HouseholdJoinOutcome.Joined -> AcceptInviteUiState.Joined
                HouseholdJoinOutcome.InvalidOrExpired -> AcceptInviteUiState.InvalidOrExpired
                HouseholdJoinOutcome.AlreadyInAHousehold -> AcceptInviteUiState.AlreadyInAHousehold
                HouseholdJoinOutcome.NetworkError ->
                    AcceptInviteUiState.Error("Couldn't join — check your connection")
            }
        }
    }

    private fun loadPreview(token: String) {
        _uiState.value = AcceptInviteUiState.Loading
        viewModelScope.launch {
            householdRepository.previewInvite(token)
                .onSuccess { preview -> _uiState.value = resolveAfterPreview(token, preview) }
                .onFailure { error ->
                    // A token the server doesn't recognise will never work; forget it.
                    if (error.isInviteNotFound()) securePreferences.clearPendingInviteToken()
                    _uiState.value = mapPreviewFailure(error)
                }
        }
    }

    /**
     * Both branches below are pre-checks so [onAccept] never has to: an anonymous session can't
     * accept at all, and a caller already in a household gets a locally-known outcome without a
     * network round trip — matching how the pending-invite inbox's own accept is written.
     */
    private suspend fun resolveAfterPreview(
        token: String,
        preview: HouseholdInvitePreview,
    ): AcceptInviteUiState = when {
        sessionManager.userSession.value !is UserSession.Authenticated -> {
            // Persisted so the sign-up round trip (which may kill the process) can resume the
            // join afterward — see AcceptInviteUiState.RequiresSignIn's doc and ADR-014 §7.
            securePreferences.savePendingInviteToken(token)
            AcceptInviteUiState.RequiresSignIn
        }
        else -> when (val household = householdRepository.observeMyHousehold().first()) {
            null -> AcceptInviteUiState.Preview(preview, token)
            else -> if (preview.isFor(household)) {
                AcceptInviteUiState.AlreadyInThisHousehold(household.name)
            } else {
                AcceptInviteUiState.AlreadyInAHousehold
            }
        }
    }

    /**
     * The preview carries no household id (backend `InvitePreviewResponse`), so this matches on what
     * it does carry: the household's name and an inviter who is in our roster. Two households
     * sharing a name *and* a member display name is the only false positive, and it only changes
     * the wording — neither branch joins or consumes the token.
     */
    private fun HouseholdInvitePreview.isFor(household: Household): Boolean =
        householdName == household.name &&
            household.members.any { it.displayName == inviterDisplayName }

    private fun Throwable.isInviteNotFound(): Boolean = (this as? HouseholdApiException)?.statusCode == 404

    private fun mapPreviewFailure(error: Throwable): AcceptInviteUiState =
        if (error.isInviteNotFound()) {
            AcceptInviteUiState.InvalidOrExpired
        } else {
            AcceptInviteUiState.Error("Couldn't load that invite")
        }
}
