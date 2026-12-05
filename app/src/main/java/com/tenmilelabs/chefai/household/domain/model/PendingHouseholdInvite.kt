package com.tenmilelabs.chefai.household.domain.model

import java.util.UUID

/**
 * An invite addressed to the signed-in user by email, from the in-app "you've been invited"
 * inbox (`GET /households/invites/pending`). Accepted/declined by [inviteId] — never a raw token,
 * which this listing never carries.
 *
 * [householdName] and [inviterDisplayName] are null (or blank) when the server predates them; a
 * UI then falls back to "you've been invited to a household" plus [expiresAt].
 */
data class PendingHouseholdInvite(
    val inviteId: UUID,
    val householdId: UUID,
    val expiresAt: Long,
    val createdAt: Long,
    val householdName: String? = null,
    val inviterDisplayName: String? = null,
)
