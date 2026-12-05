package com.tenmilelabs.chefai.core.data.local.room

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID

/**
 * One invite addressed to the signed-in user by email — the in-app "you've been invited" inbox
 * (see the households backend/Android prompts, decision 3). Deliberately carries **no `token`
 * column**: accepting an in-app invite goes by [inviteId], never a raw token — the backend never
 * hands the listing endpoint this cache is built from a raw token to accept with (see
 * `households-backend-prompt.md` §0.4).
 *
 * [householdName] and [inviterDisplayName] come from `GET /households/invites/pending`; both are
 * null when an older server doesn't send them, in which case a UI falls back to something
 * generic ("You've been invited to a household") plus [expiresAt]. Wholesale-replaced on
 * refresh, same as [HouseholdEntity]/[HouseholdMemberEntity].
 */
@Entity(tableName = "household_invites")
data class HouseholdInviteEntity(
    @PrimaryKey val inviteId: UUID,
    val householdId: UUID,
    val expiresAt: Long,
    val createdAt: Long,
    val householdName: String? = null,
    val inviterDisplayName: String? = null,
)
