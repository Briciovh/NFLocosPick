package com.softeen.nflocospicks.presentation.picks

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.softeen.nflocospicks.presentation.common.TestTags
import com.softeen.nflocospicks.presentation.common.responsiveCardWidth
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.softeen.nflocospicks.R
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.softeen.nflocospicks.domain.model.GameStatus
import com.softeen.nflocospicks.domain.model.NflSeasonCalendar
import com.softeen.nflocospicks.presentation.common.TeamLogo
import com.softeen.nflocospicks.presentation.preview.PreviewWrapper
import com.softeen.nflocospicks.presentation.preview.fakePickItem
import com.softeen.nflocospicks.presentation.preview.fakePickItemFinalCorrect
import com.softeen.nflocospicks.presentation.preview.fakePickItemFinalIncorrect
import com.softeen.nflocospicks.presentation.preview.fakePickItemLocked
import com.softeen.nflocospicks.presentation.theme.IconScaleOption
import com.softeen.nflocospicks.presentation.theme.LocalAppColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Instancia nueva por llamada (no cachear en un val de nivel de archivo): el
// usuario puede cambiar el idioma en runtime y Locale.getDefault() con él.
private fun kickoffDisplayFormat() = SimpleDateFormat("EEE, MMM d · h:mm a", Locale.getDefault())

@Composable
fun PickScreen(
    onNavigateBack: () -> Unit,
    groupHeader: @Composable () -> Unit = {},
    viewModel: PickViewModel = hiltViewModel()
) {
    val uiState          by viewModel.uiState.collectAsStateWithLifecycle()
    val errorMessage     by viewModel.errorMessage.collectAsStateWithLifecycle()
    val selectedWeekIndex by viewModel.selectedWeekIndex.collectAsStateWithLifecycle()
    val currentWeekIndex  by viewModel.currentWeekIndex.collectAsStateWithLifecycle()
    val iconScale         by viewModel.iconScale.collectAsStateWithLifecycle()

    PickScreenContent(
        uiState           = uiState,
        errorMessage      = errorMessage,
        selectedWeekIndex = selectedWeekIndex,
        showWeekTabs      = viewModel.weekTabsVisible,
        canSync           = currentWeekIndex == null || selectedWeekIndex == currentWeekIndex,
        iconScale         = iconScale,
        onNavigateBack    = onNavigateBack,
        onRetry           = { viewModel.loadData() },
        onSync            = { viewModel.triggerSync() },
        onPick            = { gameId, teamAbbr, kickoffTime, status ->
            viewModel.submitPick(gameId, teamAbbr, kickoffTime, status)
        },
        onErrorShown      = { viewModel.onErrorShown() },
        onWeekSelected    = { viewModel.onWeekSelected(it) },
        onRefresh         = { viewModel.refresh() },
        groupHeader       = groupHeader
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PickScreenContent(
    uiState: PickUiState,
    errorMessage: String?,
    selectedWeekIndex: Int = -1,
    showWeekTabs: Boolean = false,
    canSync: Boolean = true,
    iconScale: IconScaleOption = IconScaleOption.GRANDE,
    onNavigateBack: () -> Unit,
    onRetry: () -> Unit,
    onSync: () -> Unit,
    onPick: (String, String, Long, GameStatus) -> Unit,
    onErrorShown: () -> Unit,
    onWeekSelected: (Int) -> Unit = {},
    onRefresh: () -> Unit = {},
    groupHeader: @Composable () -> Unit = {}
) {
    val appColors     = LocalAppColors.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(errorMessage) {
        errorMessage?.let {
            snackbarHostState.showSnackbar(it)
            onErrorShown()
        }
    }

    Scaffold(
        containerColor = appColors.background,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData   = data,
                    containerColor = appColors.surfaceVariant,
                    contentColor   = appColors.onSurface,
                    actionColor    = appColors.primary
                )
            }
        },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text       = "NFL PICKS",
                            color      = appColors.primary,
                            fontWeight = FontWeight.ExtraBold
                        )
                        if (uiState is PickUiState.Success) {
                            val weekLabel = uiState.weekId
                                .uppercase()
                                .replace("-", " · ")
                            Text(
                                text  = weekLabel,
                                color = appColors.secondary,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector        = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint               = appColors.primary
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onSync, enabled = canSync) {
                        Icon(
                            imageVector        = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.cd_sync),
                            tint               = if (canSync) appColors.onBackground
                                                 else appColors.onBackground.copy(alpha = 0.35f)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = appColors.header)
            )
        }
    ) { innerPadding ->
      Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
        groupHeader()
        if (showWeekTabs) {
            WeekTabRow(selectedIndex = selectedWeekIndex, onWeekSelected = onWeekSelected)
        }
        Box(modifier = Modifier.weight(1f)) {
        when (uiState) {
            is PickUiState.Loading -> {
                Box(
                    modifier         = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color    = appColors.primary,
                        modifier = Modifier.testTag(TestTags.LOADING_INDICATOR)
                    )
                }
            }

            is PickUiState.Error -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text      = uiState.messageRes?.let { stringResource(it) } ?: uiState.message.orEmpty(),
                        color     = MaterialTheme.colorScheme.error,
                        style     = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier  = Modifier.testTag(TestTags.ERROR_MESSAGE)
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick  = onRetry,
                        modifier = Modifier.testTag(TestTags.RETRY_BUTTON),
                        colors   = ButtonDefaults.buttonColors(containerColor = appColors.primary)
                    ) {
                        Text(stringResource(R.string.picks_retry), color = appColors.onPrimary, fontWeight = FontWeight.Bold)
                    }
                }
            }

            is PickUiState.Success -> {
                PullToRefreshBox(
                    isRefreshing = uiState.isRefreshing,
                    onRefresh    = onRefresh,
                    modifier     = Modifier.fillMaxSize()
                ) {
                    if (uiState.items.isEmpty()) {
                        Box(
                            modifier         = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text  = stringResource(R.string.picks_no_games),
                                color = appColors.secondary,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    } else {
                        Column(modifier = Modifier.fillMaxSize()) {
                            if (uiState.isPreseason) {
                                Surface(color = appColors.primary.copy(alpha = 0.12f)) {
                                    Text(
                                        text       = stringResource(R.string.picks_preseason_subtitle),
                                        color      = appColors.primary,
                                        style      = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign  = TextAlign.Center,
                                        modifier   = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 8.dp, horizontal = 16.dp)
                                    )
                                }
                            }
                            LazyColumn(
                                modifier            = Modifier.weight(1f),
                                contentPadding      = PaddingValues(vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                items(uiState.items, key = { it.game.id }) { item ->
                                    GamePickCard(
                                        item      = item,
                                        iconScale = iconScale,
                                        onPick    = { teamAbbr ->
                                            onPick(item.game.id, teamAbbr, item.game.kickoffTime, item.game.status)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        }
      }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WeekTabRow(
    selectedIndex: Int,
    onWeekSelected: (Int) -> Unit
) {
    val appColors = LocalAppColors.current

    PrimaryScrollableTabRow(
        selectedTabIndex = selectedIndex.coerceAtLeast(0),
        containerColor   = appColors.header,
        contentColor     = appColors.primary,
        edgePadding      = 8.dp,
        modifier         = Modifier.testTag(TestTags.PICK_WEEK_TAB_ROW)
    ) {
        NflSeasonCalendar.WEEKS.forEachIndexed { index, week ->
            val isSelected = index == selectedIndex
            Tab(
                selected = isSelected,
                onClick  = { onWeekSelected(index) },
                text     = {
                    Text(
                        text       = week.tabLabel(),
                        maxLines   = 1,
                        fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Normal,
                        color      = if (isSelected) appColors.primary else appColors.secondary
                    )
                },
                modifier = Modifier.testTag("${TestTags.PICK_WEEK_TAB}_$index")
            )
        }
    }
}

@Composable
private fun GamePickCard(
    item: GamePickItem,
    iconScale: IconScaleOption,
    onPick: (String) -> Unit
) {
    val game = item.game
    val appColors = LocalAppColors.current

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .responsiveCardWidth()
            .padding(horizontal = 16.dp)
            .testTag(TestTags.PICK_GAME_CARD),
        shape  = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = appColors.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {

            // Hora + chip de estado
            Row(
                modifier              = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment     = Alignment.CenterVertically
            ) {
                Text(
                    text       = kickoffDisplayFormat().format(Date(game.kickoffTime)),
                    color      = appColors.secondary,
                    style      = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold
                )
                GameStatusChip(status = game.status, isLocked = item.isLocked)
            }

            Spacer(Modifier.height(10.dp))

            // Botones de selección: VISITANTE @ LOCAL
            Row(
                modifier              = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment     = Alignment.CenterVertically
            ) {
                TeamPickButton(
                    abbr        = game.awayTeamAbbr,
                    name        = game.awayTeam,
                    record      = game.awayTeamRecord,
                    score       = game.awayScore,
                    label       = stringResource(R.string.picks_team_away),
                    isSelected  = item.pickedTeam == game.awayTeamAbbr,
                    isLocked    = item.isLocked,
                    iconScale   = iconScale,
                    resultBadge = item.isCorrect.takeIf {
                        item.pickedTeam == game.awayTeamAbbr && game.status == GameStatus.FINAL
                    },
                    modifier    = Modifier.weight(1f),
                    onClick     = { onPick(game.awayTeamAbbr) }
                )
                Text(
                    text       = "@",
                    color      = appColors.secondary,
                    fontWeight = FontWeight.ExtraBold
                )
                TeamPickButton(
                    abbr        = game.homeTeamAbbr,
                    name        = game.homeTeam,
                    record      = game.homeTeamRecord,
                    score       = game.homeScore,
                    label       = stringResource(R.string.picks_team_home),
                    isSelected  = item.pickedTeam == game.homeTeamAbbr,
                    isLocked    = item.isLocked,
                    iconScale   = iconScale,
                    resultBadge = item.isCorrect.takeIf {
                        item.pickedTeam == game.homeTeamAbbr && game.status == GameStatus.FINAL
                    },
                    modifier    = Modifier.weight(1f),
                    onClick     = { onPick(game.homeTeamAbbr) }
                )
            }
        }
    }
}

private val TEAM_LOGO_SECTION_PADDING = 8.dp

@Composable
private fun TeamPickButton(
    abbr: String,
    name: String,
    record: String?,
    score: Int?,
    label: String,
    isSelected: Boolean,
    isLocked: Boolean,
    iconScale: IconScaleOption,
    resultBadge: Boolean?,   // null = sin badge; non-null solo si FINAL + este es el pick + ya se puntuó
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val appColors      = LocalAppColors.current
    val containerColor = if (isSelected) appColors.primary else appColors.surface
    val contentColor   = if (isSelected) appColors.onPrimary else appColors.onSurface
    val scale by animateFloatAsState(
        targetValue   = if (isSelected) 1.05f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label         = "teamPickScale"
    )

    Button(
        onClick  = onClick,
        enabled  = !isLocked,
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .testTag("${TestTags.PICK_TEAM_BUTTON}_$abbr"),
        shape    = MaterialTheme.shapes.small,
        border   = if (resultBadge != null) {
            val borderColor = if (resultBadge) appColors.success else appColors.error
            BorderStroke(2.5.dp, borderColor)
        } else null,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
        colors   = ButtonDefaults.buttonColors(
            containerColor         = containerColor,
            contentColor           = contentColor,
            disabledContainerColor = if (isSelected) appColors.primary.copy(alpha = 0.5f)
                                     else appColors.surface.copy(alpha = 0.7f),
            disabledContentColor   = if (isSelected) appColors.onPrimary.copy(alpha = 0.6f)
                                     else appColors.secondary
        )
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text       = label,
                style      = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.ExtraBold
            )
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val logoSize = (maxWidth - TEAM_LOGO_SECTION_PADDING * 2) * iconScale.multiplier
                Box {
                    TeamLogo(abbr = abbr, size = logoSize)
                    if (resultBadge != null) {
                        PickResultBadge(isCorrect = resultBadge, modifier = Modifier.align(Alignment.BottomEnd))
                    }
                }
            }
            Text(
                text      = name,
                style     = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                minLines  = 2,
                maxLines  = 2,
                overflow  = TextOverflow.Ellipsis
            )
            if (record != null) {
                Text(
                    text      = "($record)",
                    style     = MaterialTheme.typography.labelSmall,
                    color     = contentColor.copy(alpha = 0.7f),
                    textAlign = TextAlign.Center
                )
            }
            if (score != null) {
                Text(
                    text       = score.toString(),
                    style      = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color      = contentColor,
                    textAlign  = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun PickResultBadge(isCorrect: Boolean, modifier: Modifier = Modifier) {
    val appColors = LocalAppColors.current
    val tint = if (isCorrect) appColors.success else appColors.error
    Box(
        modifier = modifier
            .size(20.dp)
            .background(appColors.onSurface.copy(alpha = 0.85f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector        = if (isCorrect) Icons.Default.Check else Icons.Default.Close,
            contentDescription = stringResource(
                if (isCorrect) R.string.cd_pick_correct else R.string.cd_pick_incorrect
            ),
            tint               = tint,
            modifier           = Modifier.size(12.dp)
        )
    }
}

@Composable
private fun GameStatusChip(status: GameStatus, isLocked: Boolean) {
    val appColors = LocalAppColors.current
    val (label, tint) = when {
        status == GameStatus.FINAL       -> stringResource(R.string.game_status_final)  to MaterialTheme.colorScheme.error
        status == GameStatus.IN_PROGRESS -> stringResource(R.string.game_status_live)   to appColors.primary
        isLocked                         -> stringResource(R.string.game_status_locked) to MaterialTheme.colorScheme.error
        else                             -> return
    }
    Surface(
        shape = CircleShape,
        color = tint.copy(alpha = 0.15f)
    ) {
        Text(
            text       = label,
            color      = tint,
            style      = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier   = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0B2156)
@Composable
private fun PickScreenSuccessPreview() {
    PreviewWrapper {
        PickScreenContent(
            uiState        = PickUiState.Success(
                weekId = "2025-week-12",
                items  = listOf(fakePickItem, fakePickItemLocked)
            ),
            errorMessage   = null,
            onNavigateBack = {},
            onRetry        = {},
            onSync         = {},
            onPick         = { _, _, _, _ -> },
            onErrorShown   = {}
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0B2156)
@Composable
private fun PickScreenFinalResultPreview() {
    PreviewWrapper {
        PickScreenContent(
            uiState        = PickUiState.Success(
                weekId = "2025-week-12",
                items  = listOf(fakePickItemFinalCorrect, fakePickItemFinalIncorrect)
            ),
            errorMessage   = null,
            onNavigateBack = {},
            onRetry        = {},
            onSync         = {},
            onPick         = { _, _, _, _ -> },
            onErrorShown   = {}
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0B2156)
@Composable
private fun PickScreenPreseasonPreview() {
    PreviewWrapper {
        PickScreenContent(
            uiState        = PickUiState.Success(
                weekId      = "2025-pre-week-01",
                items       = listOf(fakePickItem, fakePickItemLocked),
                isPreseason = true
            ),
            errorMessage   = null,
            onNavigateBack = {},
            onRetry        = {},
            onSync         = {},
            onPick         = { _, _, _, _ -> },
            onErrorShown   = {}
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0B2156)
@Composable
private fun PickScreenLoadingPreview() {
    PreviewWrapper {
        PickScreenContent(
            uiState        = PickUiState.Loading,
            errorMessage   = null,
            onNavigateBack = {},
            onRetry        = {},
            onSync         = {},
            onPick         = { _, _, _, _ -> },
            onErrorShown   = {}
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0B2156)
@Composable
private fun PickScreenWeekTabsPreview() {
    PreviewWrapper {
        PickScreenContent(
            uiState           = PickUiState.Success(
                weekId = "2025-week-01",
                items  = listOf(fakePickItem, fakePickItemLocked)
            ),
            errorMessage      = null,
            selectedWeekIndex = 4,
            showWeekTabs      = true,
            onNavigateBack    = {},
            onRetry           = {},
            onSync            = {},
            onPick            = { _, _, _, _ -> },
            onErrorShown      = {},
            onWeekSelected    = {}
        )
    }
}
