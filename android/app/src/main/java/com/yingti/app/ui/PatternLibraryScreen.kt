package com.yingti.app.ui

import com.yingti.app.R
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yingti.app.auth.ConnectionConfig
import com.yingti.app.history.*
import com.yingti.app.patterns.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PatternLibraryScreen(
    config: ConnectionConfig, connected: Boolean, history: ActivityStore, onPlay: (JSONObject) -> Unit,
    onStop: () -> Unit = {}, playingId: String? = null, playbackProgress: Float? = null,
    libraryApi: LibraryApi? = null, repository: PatternLibraryRepository? = null,
    paused: Boolean = false, onPause: () -> Unit = {}, onResume: () -> Unit = {},
) {
    val strings = LocalContext.current
    val repo = repository ?: remember(config, libraryApi) { PatternLibraryRepository({ libraryApi ?: PatternApi(it) }) }
    val scope = rememberCoroutineScope()
    val state by repo.state.collectAsState()
    var detailId by remember { mutableStateOf<String?>(null) }
    var focusNote by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<PatternDefinition?>(null) }
    var undoId by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<Set<String>>(emptySet()) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var queryText by remember(state.key) { mutableStateOf(state.query) }
    val snackbar = remember { SnackbarHostState() }
    val patterns = state.patterns
    val total = state.total
    val loading = state.loading
    val error = actionError ?: state.error
    val filter = state.filter

    LaunchedEffect(repo, config) { repo.bind(config); repo.ensureLoaded() }
    LaunchedEffect(queryText) {
        if (queryText != repo.state.value.query) {
            if (queryText.isNotBlank()) delay(250)
            repo.select(repo.state.value.filter, queryText)
        }
    }
    fun update(id: String, fields: JSONObject, onSuccess: () -> Unit = {}) {
        if (id in busy) return
        busy = busy + id
        actionError = null
        scope.launch {
            try {
                val p = repo.patch(id, fields)
                onSuccess()
                // Keep an open detail alive; filtered cards are reconciled after closing it.
                val f = repo.state.value.filter
                if (detailId == null && ((f == "liked" && !p.isLiked) || (f == "favorites" && !p.isFavorite))) {
                    repo.removeLocal(id)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { actionError = e.message ?: strings.getString(R.string.ui_failed_save) }
            finally { busy = busy - id }
        }
    }
    fun play(p: PatternDefinition) {
        if (p.id == playingId) { if (paused) onResume() else onPause(); return }
        if (!connected || p.id in busy) return
        busy = busy + p.id
        scope.launch {
            try {
                val command = playbackCommand((repo.api ?: error(strings.getString(R.string.ui_library_unbound))).get(p.id))
                // The service independently validates and publishes actual execution state.
                onPlay(command)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { actionError = e.message ?: strings.getString(R.string.ui_cannot_replay) }
            finally { busy = busy - p.id }
        }
    }
    TabPage(strings.getString(R.string.ui_waves), actions = {
        HeaderAction(
            strings.getString(R.string.ui_refresh), Modifier.semantics { contentDescription = strings.getString(R.string.ui_wave_refresh) }, enabled = !loading,
        ) { scope.launch { repo.refresh() } }
    }) {
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                Modifier.fillMaxSize().testTag("wave-library"),
                verticalArrangement = Arrangement.spacedBy(PageStyle.gap),
            ) {
                item {
                    LibraryFilters(filter) { value -> scope.launch { repo.select(value, repo.state.value.query) } }
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = queryText,
                        onValueChange = { queryText = it.take(120) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("wave-search"),
                        placeholder = {
                            Text(
                                text = strings.getString(R.string.ui_search),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                        },
                        leadingIcon = {
                            Icon(Icons.Outlined.Search, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        },
                        trailingIcon = if (queryText.isNotEmpty()) {
                            {
                                IconButton(onClick = { queryText = "" }) {
                                    Icon(Icons.Outlined.Close, strings.getString(R.string.ui_clear_search), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        } else null,
                        singleLine = true,
                        shape = RoundedCornerShape(24.dp),
                        textStyle = MaterialTheme.typography.bodyMedium,
                        colors = OutlinedTextFieldDefaults.colors(
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                        ),
                    )
                }
                if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                error?.let { message -> item {
                    Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("wave-error"))
                } }
                if (!loading && patterns.isEmpty() && error == null) item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 36.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = if (state.query.isNotBlank()) strings.getString(R.string.ui_missing) else if (filter == "favorites") strings.getString(R.string.ui_empty_favorites) else strings.getString(R.string.ui_empty_likes),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = if (state.query.isNotBlank()) strings.getString(R.string.ui_search_notes) else if (filter == "favorites") strings.getString(R.string.ui_star_hint) else strings.getString(R.string.ui_heart_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(patterns, key = { it.id }) { p ->
                    PatternCard(
                        p = p,
                        connected = connected,
                        playing = p.id == playingId,
                        paused = paused,
                        progress = if (p.id == playingId) playbackProgress else null,
                        busy = p.id in busy,
                        onLike = { update(p.id, JSONObject().put("is_liked", !p.isLiked)) },
                        onFavorite = { update(p.id, JSONObject().put("is_favorite", !p.isFavorite)) },
                        onPlay = { play(p) },
                        onStop = onStop,
                        onDetail = { actionError = null; focusNote = false; detailId = p.id },
                        onDelete = { if (p.id != playingId) deleting = p },
                        onEditNote = { actionError = null; focusNote = true; detailId = p.id },
                    )
                }
                if (patterns.size < total) item {
                    TextButton(
                        enabled = !loading,
                        onClick = { scope.launch { repo.refresh(more = true) } },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("${strings.getString(R.string.ui_load_more)}（${patterns.size} / $total）", style = MaterialTheme.typography.labelLarge)
                    }
                }
                item { Spacer(Modifier.height(48.dp)) }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }
    }
    val detail = patterns.find { it.id == detailId }
    detail?.let { p ->
        PatternDetailSheet(
            p = p,
            connected = connected,
            playing = p.id == playingId,
            paused = paused,
            busy = p.id in busy,
            error = error,
            progress = if (p.id == playingId) playbackProgress else null,
            focusNote = focusNote,
            onClose = {
                detailId = null
                actionError = null
                // Reconcile locally; closing a detail no longer reloads the list.
                val f = repo.state.value.filter
                val current = repo.state.value.patterns.find { it.id == p.id }
                if (current != null && ((f == "liked" && !current.isLiked) || (f == "favorites" && !current.isFavorite))) {
                    repo.removeLocal(p.id)
                }
            },
            onLike = { update(p.id, JSONObject().put("is_liked", !p.isLiked)) },
            onFavorite = { update(p.id, JSONObject().put("is_favorite", !p.isFavorite)) },
            onSave = { changes, saved -> update(p.id, changes, saved) },
            onPlay = { play(p) },
            onStop = onStop,
        )
    }
    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { if (p.id !in busy) deleting = null },
            title = { Text(strings.getString(R.string.ui_delete_name, p.name), style = MaterialTheme.typography.titleLarge) },
            text = { Text(if (p.id == playingId) strings.getString(R.string.ui_stop_first) else strings.getString(R.string.ui_delete_hint), style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(
                    enabled = p.id !in busy && p.id != playingId,
                    onClick = {
                        busy = busy + p.id
                        scope.launch {
                            val event = history.begin(OperationSource.PHONE, strings.getString(R.string.ui_cloud_delete))
                            try {
                                val index = repo.delete(p.id)
                                history.update(event, OperationStatus.DONE)
                                deleting = null; undoId = p.id
                                val id = p.id
                                // UI offer is shorter than the server's six-second deadline.
                                scope.launch { delay(5000); if (undoId == id) { undoId = null; snackbar.currentSnackbarData?.dismiss() } }
                                if (snackbar.showSnackbar(strings.getString(R.string.ui_deleted, p.name), strings.getString(R.string.ui_undo), duration = SnackbarDuration.Indefinite) == SnackbarResult.ActionPerformed && undoId == id) {
                                    try { repo.restore(id, index); undoId = null }
                                    catch (e: CancellationException) { throw e }
                                    catch (e: Exception) { actionError = e.message ?: strings.getString(R.string.ui_undo_error) }
                                }
                            } catch (e: CancellationException) { history.update(event, OperationStatus.INTERRUPTED); throw e }
                            catch (e: Exception) { history.update(event, OperationStatus.FAILED); actionError = e.message ?: strings.getString(R.string.ui_delete_error); deleting = null }
                            finally { busy = busy - p.id }
                        }
                    },
                ) {
                    Text(strings.getString(R.string.ui_delete), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
                }
            },
            dismissButton = {
                TextButton(
                    enabled = p.id !in busy,
                    onClick = { deleting = null },
                ) {
                    Text(strings.getString(R.string.ui_cancel), style = MaterialTheme.typography.labelLarge)
                }
            },
        )
    }
}

@Composable
internal fun LibraryFilters(selected: String, onSelect: (String) -> Unit) {
    val strings = LocalContext.current
    val items = remember {
        listOf("all" to strings.getString(R.string.ui_all), "liked" to strings.getString(R.string.ui_like), "favorites" to strings.getString(R.string.ui_favorite))
    }
    val selectedIndex = when (selected) {
        "liked" -> 1
        "favorites" -> 2
        else -> 0
    }

    Surface(
        modifier = Modifier.testTag("wave-filters"),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        shape = RoundedCornerShape(24.dp),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp)
                .height(44.dp),
        ) {
            val tabWidth = maxWidth / 3

            val indicatorOffset by animateDpAsState(
                targetValue = tabWidth * selectedIndex,
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                label = "filter-indicator-offset",
            )

            // 滑动高亮胶囊块
            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(tabWidth)
                    .fillMaxHeight()
                    .background(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(20.dp),
                    ),
            )

            // 选项列表
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .selectableGroup(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items.forEach { (key, text) ->
                    val active = key == selected
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(20.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { onSelect(key) },
                            )
                            .semantics {
                                this.selected = active
                                role = Role.Tab
                            }
                            .testTag("filter-$key"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            if (key != "all") {
                                Icon(
                                    imageVector = if (key == "liked") Icons.Outlined.FavoriteBorder else Icons.Outlined.StarBorder,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                text = text,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PreferenceMarks(p: PatternDefinition, busy: Boolean, onLike: () -> Unit, onFavorite: () -> Unit) {
    val strings = LocalContext.current
    val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
    val gemini = LocalYingtiPaletteKey.current == "gemini"
    val heart = when { gemini && dark -> Color(0xFFFF85B2); gemini -> Color(0xFFE84D8A); dark -> Color(0xFFFF7597); else -> Color(0xFFDE3B5C) }
    val star = when { gemini && dark -> Color(0xFFFCD34D); gemini -> Color(0xFFF59E0B); dark -> Color(0xFFFBBF24); else -> Color(0xFFE58A1F) }
    Row {
        for (liked in listOf(true, false)) {
            val active = if (liked) p.isLiked else p.isFavorite
            val scale by animateFloatAsState(
                targetValue = if (active) 1.16f else 1f,
                animationSpec = spring(
                    dampingRatio = 0.5f,
                    stiffness = Spring.StiffnessHigh,
                ),
                label = "preference-pop",
            )
            val name = if (liked) strings.getString(R.string.ui_like) else strings.getString(R.string.ui_favorite)
            IconButton(
                onClick = if (liked) onLike else onFavorite,
                enabled = !busy,
                modifier = Modifier
                    .size(44.dp)
                    .testTag("${if (liked) "like" else "favorite"}-${p.id}")
                    .semantics {
                        stateDescription = if (active) strings.getString(R.string.ui_checked, name) else strings.getString(R.string.ui_unchecked, name)
                        contentDescription = "${if (active) strings.getString(R.string.ui_cancel) else ""}$name ${p.name}"
                    },
            ) {
                Icon(
                    imageVector = if (liked) { if (active) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder }
                                  else { if (active) Icons.Filled.Star else Icons.Outlined.StarBorder },
                    contentDescription = null,
                    modifier = Modifier.size(22.dp).scale(scale),
                    tint = if (active) { if (liked) heart else star } else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .62f),
                )
            }
        }
    }
}

@Composable
internal fun PatternCard(
    p: PatternDefinition, connected: Boolean, playing: Boolean, paused: Boolean, progress: Float?, busy: Boolean,
    onLike: () -> Unit, onFavorite: () -> Unit, onPlay: () -> Unit, onStop: () -> Unit,
    onDetail: () -> Unit, onDelete: () -> Unit, onEditNote: () -> Unit,
) {
    val strings = LocalContext.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("card-${p.id}")
            .frostedBackground(),
        shape = PageStyle.cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = LocalBubbleAlpha.current),
        border = BorderStroke(
            width = if (playing) 1.5.dp else 1.dp,
            color = if (playing) MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                   else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        ),
    ) {
        Column(Modifier.padding(PageStyle.cardPadding)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = p.name,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                PreferenceMarks(p, busy, onLike, onFavorite)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = p.durationLabel,
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = " · ",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (p.description.isNotBlank()) {
                    Text(
                        text = p.description,
                        modifier = Modifier
                            .clickable(onClick = onEditNote)
                            .testTag("note-${p.id}"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        text = strings.getString(R.string.ui_add_note),
                        modifier = Modifier
                            .clickable(onClick = onEditNote)
                            .testTag("add-note-${p.id}"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            WaveformPreview(p, progress = progress)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onPlay,
                    enabled = playing || (connected && !busy),
                    modifier = Modifier.testTag("play-${p.id}"),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 9.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(if (playing && !paused) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (playing) { if (paused) strings.getString(R.string.ui_continue_action) else strings.getString(R.string.ui_pause) } else strings.getString(R.string.ui_replay), style = MaterialTheme.typography.labelLarge)
                }
                if (playing) {
                    IconButton(onClick = onStop, modifier = Modifier.size(40.dp).testTag("stop-${p.id}")) {
                        Icon(Icons.Filled.Stop, strings.getString(R.string.ui_stop_play), Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = onDetail,
                    modifier = Modifier.testTag("detail-${p.id}"),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Text(strings.getString(R.string.ui_details), style = MaterialTheme.typography.labelLarge)
                }
                TextButton(
                    onClick = onDelete,
                    enabled = !p.builtin && !busy && !playing,
                    modifier = Modifier.testTag("delete-${p.id}"),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
                ) {
                    Text(strings.getString(R.string.ui_delete), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PatternDetailSheet(
    p: PatternDefinition, connected: Boolean, playing: Boolean, paused: Boolean, busy: Boolean, error: String?, progress: Float?,
    focusNote: Boolean,
    onClose: () -> Unit, onLike: () -> Unit, onFavorite: () -> Unit,
    onSave: (JSONObject, () -> Unit) -> Unit, onPlay: () -> Unit, onStop: () -> Unit,
) {
    val strings = LocalContext.current
    var note by remember(p.id) { mutableStateOf(p.description) }
    var savedNote by remember(p.id) { mutableStateOf(p.description) }
    var draftRepeat by remember(p.id) { mutableIntStateOf(p.repeat) }
    var savedRepeat by remember(p.id) { mutableIntStateOf(p.repeat) }
    var saved by remember(p.id) { mutableStateOf(false) }
    var unsaved by remember(p.id) { mutableStateOf(false) }
    var command by remember(p.id) { mutableStateOf(false) }
    val maxRepeat = minOf(60, (600_000 / p.oneMs).toInt()).coerceAtLeast(1)
    val noteDirty = note != savedNote
    val repeatDirty = draftRepeat != savedRepeat
    val dirty = noteDirty || repeatDirty
    val latestDirty by rememberUpdatedState(dirty)
    val latestBusy by rememberUpdatedState(busy)
    val noteFocus = remember { FocusRequester() }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { target ->
        if (target == SheetValue.Hidden && latestDirty) { unsaved = true; false } else !latestBusy
    })
    fun close() { if (dirty) unsaved = true else if (!busy) onClose() }
    fun save(closeAfter: Boolean = false) {
        val changes = JSONObject()
        if (noteDirty) changes.put("description", note)
        if (repeatDirty) changes.put("repeat", draftRepeat)
        if (changes.length() == 0) { if (closeAfter) onClose(); return }
        onSave(changes) {
            savedNote = note.trim(); note = savedNote
            savedRepeat = draftRepeat
            saved = true; unsaved = false
            if (closeAfter) onClose()
        }
    }
    LaunchedEffect(focusNote) { if (focusNote) runCatching { noteFocus.requestFocus() } }
    ModalBottomSheet(
        onDismissRequest = { close() },
        sheetState = sheet,
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 720.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = p.name,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                PreferenceMarks(p, busy, onLike, onFavorite)
                IconButton(onClick = { close() }, enabled = !busy, modifier = Modifier.testTag("close-detail")) {
                    Icon(Icons.Outlined.Close, strings.getString(R.string.ui_close_details))
                }
            }
            Text(
                text = "${secondsLabel(p.totalMs)} ${strings.getString(R.string.ui_seconds)} · ${if (p.hasChannel("vibrate") && p.hasChannel("constrict")) strings.getString(R.string.ui_dual) else if (p.hasChannel("constrict")) strings.getString(R.string.ui_suction_wave) else strings.getString(R.string.ui_vibration_wave)}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(16.dp))
            WaveformPreview(p.copy(repeat = if (p.builtin) p.repeat else draftRepeat), command, progress)
            Spacer(Modifier.height(22.dp))
            if (!p.builtin) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(strings.getString(R.string.ui_repeat_count), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    IconButton(
                        onClick = { if (draftRepeat > 1) { draftRepeat--; saved = false } },
                        enabled = draftRepeat > 1,
                        modifier = Modifier.testTag("repeat-minus"),
                    ) {
                        Icon(Icons.Outlined.Remove, strings.getString(R.string.ui_decrease))
                    }
                    Text("$draftRepeat", modifier = Modifier.testTag("repeat-value"), style = MaterialTheme.typography.titleMedium)
                    IconButton(
                        onClick = { if (draftRepeat < maxRepeat) { draftRepeat++; saved = false } },
                        enabled = draftRepeat < maxRepeat,
                        modifier = Modifier.testTag("repeat-plus"),
                    ) {
                        Icon(Icons.Outlined.Add, strings.getString(R.string.ui_increase_count))
                    }
                    TextButton(
                        onClick = {
                            onSave(JSONObject().put("repeat", draftRepeat)) {
                                savedRepeat = draftRepeat; saved = true
                            }
                        },
                        enabled = repeatDirty && !busy,
                        modifier = Modifier.testTag("save-repeat"),
                    ) {
                        Text(strings.getString(R.string.ui_save), style = MaterialTheme.typography.labelLarge)
                    }
                }
                Text(
                    text = "${secondsLabel(p.oneMs)}${strings.getString(R.string.ui_seconds)} × $draftRepeat = ${secondsLabel(p.oneMs * draftRepeat)}${strings.getString(R.string.ui_seconds)}",
                    modifier = Modifier.testTag("repeat-summary"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (draftRepeat == maxRepeat && maxRepeat < 60) {
                    Text(strings.getString(R.string.ui_cap), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(16.dp))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(strings.getString(R.string.ui_note), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Text(strings.getString(R.string.ui_note_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Column {
                    TextField(
                        value = note,
                        onValueChange = { note = it.take(120); saved = false },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(noteFocus)
                            .testTag("wave-note"),
                        placeholder = {
                            Text(
                                text = strings.getString(R.string.ui_note_input),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                        },
                        minLines = 3,
                        maxLines = 5,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        textStyle = MaterialTheme.typography.bodyMedium,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 8.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (saved) Text(strings.getString(R.string.ui_saved), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                        IconButton(
                            onClick = {
                                onSave(JSONObject().put("description", note)) {
                                    savedNote = note.trim(); note = savedNote; saved = true; unsaved = false
                                }
                            },
                            enabled = noteDirty && !busy,
                            modifier = Modifier.testTag("save-note"),
                        ) {
                            Icon(Icons.Outlined.Save, strings.getString(R.string.ui_save_note), Modifier.size(20.dp))
                        }
                    }
                }
            }
            Text(
                text = "${note.length}/120",
                modifier = Modifier.align(Alignment.End).padding(top = 4.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
            )
            error?.let {
                Text(
                    text = it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 20.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
            Text(strings.getString(R.string.ui_steps), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                for (raw in listOf(false, true)) {
                    TextButton(
                        onClick = { command = raw },
                        modifier = Modifier.weight(1f).testTag(if (raw) "command-view" else "rhythm-view"),
                        colors = ButtonDefaults.textButtonColors(
                            containerColor = if (command == raw) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        ),
                    ) {
                        Text(if (raw) strings.getString(R.string.ui_commands) else strings.getString(R.string.ui_rhythms), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Text(strings.getString(R.string.ui_duration), Modifier.weight(.7f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(strings.getString(R.string.ui_level), Modifier.weight(1.4f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(strings.getString(R.string.ui_suction), Modifier.weight(1.4f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            p.steps.forEach { step ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .4f))
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                    Text("${secondsLabel(step.durationMs)}s", Modifier.weight(.7f), style = MaterialTheme.typography.bodyMedium)
                    val gear = kotlin.math.round(step.vibrate * 10).toInt().coerceIn(0, 10)
                    Text(
                        text = if (command) step.vibrate.toString() else "$gear · ${WaveformGeometry.vibrationNames[gear]}",
                        modifier = Modifier.weight(1.4f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = if (step.constrict == 0.0) strings.getString(R.string.ui_stop) else if (command) "${step.constrict} · ${strings.getString(R.string.ui_mode)} ${step.mode}" else "${kotlin.math.round(step.constrict * 5).toInt()}/5 · ${strings.statusText(WaveformGeometry.suctionNames[step.mode].orEmpty())}",
                        modifier = Modifier.weight(1.4f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (!connected && !playing) {
                Text(strings.getString(R.string.ui_no_device), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
            }
            Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = onPlay,
                    enabled = playing || (connected && !busy),
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text(if (playing) { if (paused) strings.getString(R.string.ui_resume) else strings.getString(R.string.ui_pause) } else strings.getString(R.string.ui_replay), style = MaterialTheme.typography.labelLarge)
                }
                if (playing) {
                    Spacer(Modifier.width(10.dp))
                    OutlinedButton(onClick = onStop, modifier = Modifier.testTag("detail-stop"), shape = RoundedCornerShape(16.dp)) {
                        Text(strings.getString(R.string.ui_stop), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
    if (unsaved) AlertDialog(
        onDismissRequest = { if (!busy) unsaved = false },
        title = { Text(strings.getString(R.string.ui_unsaved), style = MaterialTheme.typography.titleLarge) },
        text = { Text(strings.getString(R.string.ui_changes), style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            TextButton(enabled = !busy, onClick = { save(closeAfter = true) }) {
                Text(strings.getString(R.string.ui_save_close), style = MaterialTheme.typography.labelLarge)
            }
        },
        dismissButton = {
            Row {
                TextButton(enabled = !busy, onClick = { unsaved = false }) {
                    Text(strings.getString(R.string.ui_edit_more), style = MaterialTheme.typography.labelLarge)
                }
                TextButton(enabled = !busy, onClick = { note = savedNote; draftRepeat = savedRepeat; unsaved = false; onClose() }) {
                    Text(strings.getString(R.string.ui_discard), style = MaterialTheme.typography.labelLarge)
                }
            }
        },
    )
}
