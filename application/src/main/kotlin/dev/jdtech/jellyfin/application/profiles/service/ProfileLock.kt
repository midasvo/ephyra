package dev.jdtech.jellyfin.application.profiles.service

import dev.jdtech.jellyfin.application.profiles.port.UserLocks
import dev.jdtech.jellyfin.application.server.port.StoredUsers
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.server.model.ProfileLockType
import dev.jdtech.jellyfin.domain.server.model.User
import dev.jdtech.jellyfin.domain.server.model.hasPin
import dev.jdtech.jellyfin.domain.server.model.profileLockType
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * CE (#299): the local PIN of a profile, and which profile this process has unlocked.
 *
 * The PIN is a salted hash on the user's row ([User.pinHash]); it never leaves the device. A
 * profile stays unlocked until the app leaves it or the process ends. Removing the user or its
 * server, or signing in again (which rewrites the row), removes the PIN.
 *
 * #1384: an unlock is for one turn of the user on [active] ([ActiveServerHolder.accountTurn]).
 * Everything that changes the user or the server writes there, so whatever ends the turn locks the
 * profile, and no caller has to say so.
 *
 * Since #330 the lock can also be an unlock pattern ([User.lockType]), offered on phone only. A
 * profile has one lock at a time: setting a pattern replaces its PIN and the other way round.
 *
 * One instance per process: `data`'s `DatabaseModule` provides it as a singleton.
 */
class ProfileLock(
    private val storedUsers: StoredUsers,
    private val userLocks: UserLocks,
    private val active: ActiveServerHolder,
    /** Where the deliberately slow hashing runs. */
    private val hashDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    /** [userId] is unlocked while turn [number] lasts. */
    private data class Unlock(val userId: UserId, val number: Long)

    /**
     * [valid] holds the unlocks for this turn and the next: right before a switch both the profile
     * that is on and the one that comes are open. [earlier] holds every profile unlocked in this
     * process, for the moments in which the database and [active] name different users
     * ([isLocked]).
     */
    private data class Unlocks(
        val valid: Set<Unlock> = emptySet(),
        val earlier: Set<UserId> = emptySet(),
    )

    private val unlocks = MutableStateFlow(Unlocks())

    /** The turn the process started in; only there can [User.pinOnStart] leave out the lock. */
    private val startTurn = active.accountTurn.value.number

    suspend fun hasPin(userId: UserId): Boolean = storedUsers.user(userId)?.hasPin == true

    /**
     * Sets or replaces the PIN. The profile counts as unlocked (before the row changes, so the
     * start lock never shows): its owner just typed the PIN.
     */
    suspend fun setPin(userId: UserId, pin: String) {
        require(ProfilePinHasher.isValid(pin)) { "A PIN is 4 to 6 digits" }
        val salt = ProfilePinHasher.newSalt()
        val hash = withContext(hashDispatcher) { ProfilePinHasher.hash(pin, salt) }
        unlock(userId)
        userLocks.setUserPin(userId, hash, salt)
    }

    /**
     * CE (#330): sets or replaces the lock with a pattern, replacing a PIN. Unlocks the profile, as
     * [setPin] does.
     */
    suspend fun setPattern(userId: UserId, dots: List<Int>) {
        require(ProfilePattern.isValid(dots)) { "A pattern connects 4 or more distinct dots" }
        val salt = ProfilePinHasher.newSalt()
        val hash =
            withContext(hashDispatcher) {
                ProfilePinHasher.hash(ProfilePattern.serialize(dots), salt)
            }
        unlock(userId)
        userLocks.setUserPattern(userId, hash, salt)
    }

    /** Removes the profile's lock, PIN or pattern. */
    suspend fun clearPin(userId: UserId) {
        userLocks.setUserPin(userId, null, null)
    }

    /** CE (#330): the type of the profile's lock, or null when it has none. */
    suspend fun lockType(userId: UserId): ProfileLockType? =
        storedUsers.user(userId)?.profileLockType

    /** Changed from inside the profile, so it stays open when the start lock is turned on. */
    suspend fun setPinOnStart(userId: UserId, pinOnStart: Boolean) {
        unlock(userId)
        userLocks.setUserPinOnStart(userId, pinOnStart)
    }

    /**
     * True when [pin] is the profile's PIN, or the profile has no lock. False for a pattern lock.
     */
    suspend fun verifyPin(userId: UserId, pin: String): Boolean =
        verify(userId, ProfileLockEntry.Pin(pin))

    /** CE (#330): true when [dots] is the profile's pattern, or the profile has no lock. */
    suspend fun verifyPattern(userId: UserId, dots: List<Int>): Boolean =
        verify(userId, ProfileLockEntry.Pattern(dots))

    /**
     * CE (#330): true when [entry] unlocks the profile, or the profile has no lock. An entry of the
     * other type (digits for a pattern lock) never does.
     */
    suspend fun verify(userId: UserId, entry: ProfileLockEntry): Boolean {
        val user = storedUsers.user(userId) ?: return false
        val hash = user.pinHash ?: return true
        val salt = user.pinSalt ?: return false
        if (user.profileLockType != entry.type) return false
        return withContext(hashDispatcher) { ProfilePinHasher.verify(entry, salt, hash) }
    }

    /** Whether [userId] is on, and was unlocked for this turn. */
    private fun isOpen(userId: UserId): Boolean {
        val turn = active.accountTurn.value
        return turn.userId == userId && Unlock(userId, turn.number) in unlocks.value.valid
    }

    /** Whether switching to [userId] has to ask for its PIN first. */
    suspend fun needsPinToSwitch(userId: UserId): Boolean = !isOpen(userId) && hasPin(userId)

    /**
     * Unlocks [userId] until the app leaves that profile. When it is not on yet, the unlock is for
     * the next turn: call this right before the switch.
     */
    fun unlock(userId: UserId) {
        val turn = active.accountTurn.value
        val number = if (turn.userId == userId) turn.number else turn.number + 1
        unlocks.update { now ->
            Unlocks(
                valid =
                    now.valid.filterTo(HashSet()) { it.number >= turn.number } +
                        Unlock(userId, number),
                earlier = now.earlier + userId,
            )
        }
    }

    /**
     * Whether [user], the current user in the database, has to be unlocked before Home shows. The
     * profile the process starts in can go without ([User.pinOnStart]). One the app came to later
     * cannot, for example by picking its server.
     *
     * A switch writes the database and [active] one after the other, and the database reports it
     * later still. While the two name different users, a profile unlocked earlier stays open, so
     * the lock does not flash on the one the app is leaving.
     */
    fun isLocked(user: User?): Boolean {
        if (user == null || !user.hasPin) return false
        val turn = active.accountTurn.value
        if (turn.userId != user.id) return user.pinOnStart && user.id !in unlocks.value.earlier
        return !isOpen(user.id) && (user.pinOnStart || turn.number != startTurn)
    }

    /** [isLocked] for each current user [users] reports, again on each unlock and each turn. */
    fun observeLocked(users: Flow<User?>): Flow<Boolean> =
        combine(users, unlocks, active.accountTurn) { user, _, _ -> isLocked(user) }
}
