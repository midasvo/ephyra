package dev.jdtech.jellyfin.setup.presentation.pin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jdtech.jellyfin.application.profiles.service.ProfileLock
import dev.jdtech.jellyfin.application.profiles.service.ProfileLockEntry
import dev.jdtech.jellyfin.domain.server.model.profileLockType
import dev.jdtech.jellyfin.setup.domain.SetupRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Neither [open] nor a [prompt]: still looking whether the profile has a lock. */
data class ProfileLockCheckState(val open: Boolean = false, val prompt: PinPrompt? = null)

sealed interface ProfileLockCheckAction {
    data class OnPinSubmit(val pin: String) : ProfileLockCheckAction

    data class OnPatternSubmit(val dots: List<Int>) : ProfileLockCheckAction
}

/**
 * CE (#1379): asks for the current profile's PIN or pattern once more before a page that more than
 * its own user should not get to (the Server page), also when the profile is unlocked. A profile
 * without a lock goes straight through. One view model for one visit: the next one asks again.
 */
@HiltViewModel
class ProfileLockCheckViewModel
@Inject
constructor(private val repository: SetupRepository, private val profileLock: ProfileLock) :
    ViewModel() {
    private val _state = MutableStateFlow(ProfileLockCheckState())
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val user = repository.getCurrentUser() ?: return@launch
            val lockType = user.profileLockType
            _state.value =
                if (lockType == null) ProfileLockCheckState(open = true)
                else
                    ProfileLockCheckState(
                        prompt = PinPrompt(user.id, user.name, lockType = lockType),
                    )
        }
    }

    fun onAction(action: ProfileLockCheckAction) {
        when (action) {
            is ProfileLockCheckAction.OnPinSubmit -> submit(ProfileLockEntry.Pin(action.pin))
            is ProfileLockCheckAction.OnPatternSubmit ->
                submit(ProfileLockEntry.Pattern(action.dots))
        }
    }

    private fun submit(entry: ProfileLockEntry) {
        val prompt = _state.value.prompt ?: return
        viewModelScope.launch {
            if (profileLock.verify(prompt.userId, entry)) {
                _state.value = ProfileLockCheckState(open = true)
            } else {
                _state.update { it.copy(prompt = prompt.rejected(PinError.WRONG)) }
            }
        }
    }
}
