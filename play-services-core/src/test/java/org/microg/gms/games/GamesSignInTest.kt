/*
 * SPDX-FileCopyrightText: 2023 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.games

import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.Scopes
import com.google.android.gms.common.api.Scope
import org.junit.Assert.assertEquals
import org.junit.Test
import org.microg.gms.auth.signin.resolveOAuthScopes

class GamesSignInTest {

    @Test
    fun resolveOAuthScopes_deduplicatesGamesLiteScope() {
        val options = GoogleSignInOptions.Builder()
            .requestScopes(Scope(Scopes.GAMES_LITE))
            .build()

        val resolved = resolveOAuthScopes(options)
        assertEquals(listOf(Scope(Scopes.GAMES_LITE)), resolved)
        assertEquals("oauth2:${Scopes.GAMES_LITE}", "oauth2:${resolved.joinToString(" ")}")
    }

    @Test
    fun resolveOAuthScopes_addsGamesLiteWhenOnlyGamesRequested() {
        val options = GoogleSignInOptions.Builder()
            .requestScopes(Scope(Scopes.GAMES))
            .build()

        val resolved = resolveOAuthScopes(options)
        assertEquals(listOf(Scope(Scopes.GAMES), Scope(Scopes.GAMES_LITE)), resolved)
    }

    @Test
    fun realScopes_matchesResolvedGamesLiteTokenKey() {
        val scopes = emptyList<Scope>().realScopes.toList()
        assertEquals(listOf(Scope(Scopes.GAMES_LITE)), scopes)
        assertEquals("oauth2:${Scopes.GAMES_LITE}", "oauth2:${scopes.joinToString(" ")}")
    }
}
