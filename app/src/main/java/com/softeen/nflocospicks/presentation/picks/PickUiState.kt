package com.softeen.nflocospicks.presentation.picks

import androidx.annotation.StringRes
import com.softeen.nflocospicks.domain.model.Game

data class GamePickItem(
    val game: Game,
    val pickedTeam: String?,   // null = sin pick aún
    val isLocked: Boolean,     // true cuando kickoffTime ya pasó
    val isCorrect: Boolean? = null   // null hasta que el juego sea FINAL y Pick se puntúe (ver Pick.isCorrect)
)

sealed class PickUiState {
    data object Loading : PickUiState()
    data class Success(
        val items: List<GamePickItem>,
        val weekId: String,
        val isPreseason: Boolean = false,
        val isRefreshing: Boolean = false
    ) : PickUiState()
    data class Error(
        val message: String? = null,
        @StringRes val messageRes: Int? = null   // tiene prioridad sobre message
    ) : PickUiState()
}
