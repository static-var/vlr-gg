/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.featurematches.usecase

import dev.staticvar.vlr.domain.model.MatchDetails
import dev.staticvar.vlr.domain.model.MatchPreview
import dev.staticvar.vlr.domain.repository.MatchRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

@OptIn(ExperimentalCoroutinesApi::class)
class MatchesUseCasesTest {
  @Test
  fun refreshMatchesDelegatesRepositoryFailure() {
    runTest {
      val expected = IllegalStateException("match refresh failed")
      val repository = FakeMatchRepository {
        Result.failure(expected)
      }

      val result = RefreshMatchesUseCase(repository)()

      assertSame(expected, result.exceptionOrNull())
      assertEquals(1, repository.refreshMatchesCalls)
    }
  }

  private class FakeMatchRepository(private val onRefreshMatches: suspend () -> Result<Unit>) : MatchRepository {
    var refreshMatchesCalls: Int = 0
      private set

    override fun getMatches(): Flow<List<MatchPreview>> = flowOf(emptyList())

    override fun getMatchDetails(matchId: String): Flow<MatchDetails?> = flowOf(null)

    override suspend fun addToFavorites(matchId: String): Result<Unit> = Result.success(Unit)

    override suspend fun removeFromFavorites(matchId: String): Result<Unit> = Result.success(Unit)

    override suspend fun refreshMatches(): Result<Unit> {
      refreshMatchesCalls += 1
      return onRefreshMatches()
    }

    override suspend fun refreshMatchDetails(matchId: String): Result<Unit> = Result.success(Unit)
  }
}
