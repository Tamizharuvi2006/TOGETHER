package com.together.music.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AvailableUser(val id: String, val nickname: String)
data class ConnectionState(
    val configured: Boolean = false,
    val loading: Boolean = false,
    val availableUsers: List<AvailableUser> = emptyList(),
    val connectingUserId: String? = null,
    val connectedUser: AvailableUser? = null,
    val error: String? = null
)

/** A live implementation must expose only the approved partner in the private two-person space. */
interface ConnectionRepository {
    val state: StateFlow<ConnectionState>
    suspend fun refresh()
    suspend fun connect(userId: String)
}

/** Explicit unavailable state until Firebase authentication and presence are configured. */
class UnconfiguredConnectionRepository : ConnectionRepository {
    private val mutable = MutableStateFlow(ConnectionState())
    override val state = mutable.asStateFlow()
    override suspend fun refresh() { mutable.value = ConnectionState(error = "Live users need Firebase setup. No user discovery has been performed.") }
    override suspend fun connect(userId: String) { mutable.value = ConnectionState(error = "Connection is unavailable until Firebase is set up.") }
}
