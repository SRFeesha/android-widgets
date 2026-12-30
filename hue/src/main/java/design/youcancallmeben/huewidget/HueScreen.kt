package design.youcancallmeben.huewidget

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private val MAX_CONTENT_WIDTH = 600.dp
private const val HELP = "Scenes are made in the Hue app. The widget works only on your home Wi-Fi."
private const val CHOOSE_SCENE = "Choose scene"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HueScreen(model: HueViewModel) {
    val state by model.state.collectAsStateWithLifecycle(null)
    val context = LocalContext.current
    var disconnecting by rememberSaveable { mutableStateOf(false) }
    var pinMessage by remember { mutableStateOf("") }
    BackHandler(enabled = model.reconnecting, onBack = model::leaveReconnect)
    val setup = state?.setup

    Scaffold(topBar = { TopAppBar(title = { Text(context.getString(R.string.app_name)) }) }) { insets ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding()) {
            LazyColumn(
                Modifier.fillMaxSize(),
                // On a wide screen the content stays a readable column, but all of it scrolls.
                contentPadding = PaddingValues(horizontal = maxOf(24.dp, (maxWidth - MAX_CONTENT_WIDTH) / 2), vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (model.connected == null || state == null) {
                    item { CircularProgressIndicator() }
                } else if (model.connected == false || model.reconnecting) {
                    item { Connect(model) }
                } else {
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            HueGraph.addWidget?.let { add ->
                                Button({
                                    pinMessage = if (add(context)) "" else
                                        "Add ${context.getString(R.string.app_name)} from your launcher’s widget picker."
                                }) { Text("Add widget") }
                            }
                            OutlinedButton(model::refresh, enabled = !model.loading) {
                                Text(if (model.loading) "Refreshing…" else "Refresh")
                            }
                        }
                        if (pinMessage.isNotEmpty()) Notice(pinMessage, isError = false)
                        ProblemNotice(model)
                    }
                    if (setup != null) {
                        listOf(setup.first, setup.second).forEachIndexed { place, room ->
                            item(key = "room$place") {
                                RoomHeading(place, room) { model.pickRoom(place) }
                            }
                            room?.keys?.forEach { key ->
                                item(key = "key-${key.id}") {
                                    SceneKeyRow(key, edit = { model.open(key.id) }, show = { model.hide(key.id, !it) })
                                }
                            }
                        }
                    }
                    item { Text(HELP, style = MaterialTheme.typography.bodyMedium) }
                    item { TextButton({ disconnecting = true }) { Text("Disconnect") } }
                }
            }
        }
    }

    if (model.connected == true && !model.reconnecting && setup != null) {
        model.picking?.let { place -> key(place) { RoomEditor(model, setup, place) } }
        val room = setup.rooms.firstOrNull { room -> room.keys.any { it.id == model.editing } }
        val sceneKey = room?.keys?.firstOrNull { it.id == model.editing }
        if (room != null && sceneKey != null) key(sceneKey.id) { KeyEditor(model, room, sceneKey) }
    }
    if (disconnecting) AlertDialog(
        onDismissRequest = { disconnecting = false },
        title = { Text("Disconnect?") },
        text = {
            Text(
                "This removes the Bridge login and your keys from this phone, and cancels a running off timer. " +
                    "To remove the app's access, go to account.meethue.com/apps.",
                Modifier.verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = { TextButton({ disconnecting = false; model.disconnect() }) { Text("Disconnect") } },
        dismissButton = { TextButton({ disconnecting = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Connect(model: HueViewModel) {
    var address by rememberSaveable { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        when (val step = model.connecting) {
            Connecting.Idle -> {
                Heading("Connect Bridge", MaterialTheme.typography.headlineMedium)
                Text("Put your phone on your home Wi-Fi and stand near your Bridge.")
                Button(model::search) { Text("Search") }
                if (model.notice.isNotEmpty()) Notice(model.notice, isError = model.notice != DISCONNECTED)
                OutlinedTextField(
                    address, { address = it }, Modifier.fillMaxWidth(),
                    label = { Text("Bridge address") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { model.connect(address) }),
                )
                OutlinedButton({ model.connect(address) }, enabled = cleanAddress(address).isNotEmpty()) { Text("Connect") }
                if (model.reconnecting) TextButton(model::leaveReconnect) { Text("Cancel") }
                Text(HELP, style = MaterialTheme.typography.bodyMedium)
            }
            Connecting.Searching -> {
                Heading("Searching…", MaterialTheme.typography.headlineMedium)
                CircularProgressIndicator()
                TextButton(model::cancelConnect) { Text("Cancel") }
            }
            is Connecting.Choose -> {
                Heading("Choose your Bridge", MaterialTheme.typography.headlineMedium)
                step.bridges.forEach { found ->
                    OutlinedButton({ model.connect(found.host) }, Modifier.fillMaxWidth()) { Text("Bridge at ${found.host}") }
                }
                TextButton(model::cancelConnect) { Text("Cancel") }
            }
            is Connecting.Pressing -> {
                Heading("Press the button on your Bridge", MaterialTheme.typography.headlineMedium)
                Text("Waiting about 30 seconds.", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                CircularProgressIndicator()
                TextButton(model::cancelConnect) { Text("Cancel") }
            }
        }
    }
}

@Composable
private fun ProblemNotice(model: HueViewModel) {
    val problem = model.problem ?: return
    Notice(problemText(problem), isError = true)
    if (problem == Problem.PAIR_AGAIN) TextButton(model::reconnect) { Text("Connect again") }
}

private fun problemText(problem: Problem) = when (problem) {
    Problem.UNREACHABLE -> "Can't reach your Bridge. Check your Wi-Fi."
    Problem.PAIR_AGAIN -> "Your Bridge no longer accepts this app. Connect it again."
    Problem.FAILED -> "The Bridge didn't answer properly. Try again."
}

@Composable
private fun RoomHeading(place: Int, room: SavedRoom?, change: () -> Unit) {
    val label = if (place == 0) "first room" else "second room"
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Heading(room?.let { "${it.emoji} ${it.name}" } ?: "No $label", MaterialTheme.typography.titleLarge)
        }
        TextButton(
            change,
            Modifier.semantics { contentDescription = if (room == null) "Choose $label" else "Change ${room.name}" },
        ) { Text(if (room == null) "Choose" else "Change") }
    }
}

@Composable
private fun SceneKeyRow(key: SceneKey, edit: () -> Unit, show: (Boolean) -> Unit) {
    val scene = key.scene?.takeUnless { it.missing }
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).heightIn(min = 56.dp)
                    .clickable(onClickLabel = "Edit name, emoji and scene", role = Role.Button, onClick = edit)
                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(key.emoji, style = MaterialTheme.typography.titleLarge)
                Column {
                    Text(key.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        scene?.name ?: CHOOSE_SCENE,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (scene == null) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Switch(!key.hidden, show, Modifier.semantics { contentDescription = "Show ${key.name} in widget" })
        }
    }
}

@Composable
private fun RoomEditor(model: HueViewModel, setup: Setup, place: Int) {
    val current = if (place == 0) setup.first else setup.second
    val other = if (place == 0) setup.second else setup.first
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var typedName by rememberSaveable { mutableStateOf<String?>(null) }
    var typedEmoji by rememberSaveable { mutableStateOf<String?>(null) }
    val rooms = model.bridge?.rooms?.filter { it.id != other?.id }
    val draft = roomDraft(current, rooms, picked, typedName, typedEmoji)
    AlertDialog(
        onDismissRequest = model::closeRoom,
        title = { Text(if (place == 0) "First room" else "Second room") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                NameAndEmoji(draft.name, draft.emoji, { typedName = it }, { typedEmoji = it })
                Heading("Room", MaterialTheme.typography.titleMedium)
                ReadStatus(model)
                Column(Modifier.selectableGroup()) {
                    rooms?.forEach { room ->
                        Choice(room.name, selected = room.id == draft.roomId) {
                            if (room.id == draft.roomId) return@Choice
                            picked = room.id
                            typedName = null
                            typedEmoji = null
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                {
                    draft.roomId?.let { model.saveRoom(place, it, typedName, typedEmoji) }
                    model.closeRoom()
                },
                enabled = draft.canSave,
            ) { Text("Save") }
        },
        dismissButton = { TextButton(model::closeRoom) { Text("Cancel") } },
    )
}

@Composable
private fun NameAndEmoji(name: String, emoji: String, onName: (String) -> Unit, onEmoji: (String) -> Unit) {
    OutlinedTextField(name, onName, label = { Text("Name") }, singleLine = true)
    OutlinedTextField(
        // Typing after the old emoji replaces it, so there is no need to delete first.
        emoji, { onEmoji(lastGrapheme(it)) },
        label = { Text("Emoji") }, singleLine = true,
        isError = !isSingleEmoji(emoji),
        supportingText = { if (!isSingleEmoji(emoji)) Text("Type one emoji") },
    )
}

@Composable
private fun KeyEditor(model: HueViewModel, room: SavedRoom, key: SceneKey) {
    var name by rememberSaveable { mutableStateOf(key.name) }
    var emoji by rememberSaveable { mutableStateOf(key.emoji) }
    var changed by rememberSaveable { mutableStateOf(false) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = if (changed) chosen else key.scene?.takeUnless { it.missing }?.id
    val scenes = model.bridge?.scenes?.filter { it.roomId == room.id }.orEmpty()
    fun choose(sceneId: String?) {
        changed = true
        chosen = sceneId
    }
    AlertDialog(
        onDismissRequest = model::close,
        title = { Text("Edit ${key.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                NameAndEmoji(name, emoji, { name = it }, { emoji = it })
                Heading("Scene", MaterialTheme.typography.titleMedium)
                ReadStatus(model)
                val bound = key.scene
                if (bound?.missing == true) Text("${bound.name} is no longer on the Bridge.")
                if (!model.loading && changed && chosen != null && scenes.none { it.id == chosen }) Notice("That scene isn't in the list any more. Choose another.", isError = true)
                Column(Modifier.selectableGroup()) {
                    Choice("No scene", selected = selected == null) { choose(null) }
                    // The current choice stays in the list while the Bridge can't be asked.
                    if (bound != null && !bound.missing && scenes.none { it.id == bound.id }) {
                        Choice(bound.name, selected = selected == bound.id) { changed = false }
                    }
                    scenes.zip(listNames(scenes)).forEach { (scene, label) ->
                        Choice(label, selected = selected == scene.id) { choose(scene.id) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                {
                    model.saveKey(key.id, name, emoji, changed, chosen)
                    model.close()
                },
                enabled = canSaveKey(name, emoji, changed, chosen, scenes),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(model::close) { Text("Cancel") } },
    )
}

@Composable
private fun ReadStatus(model: HueViewModel) {
    if (model.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    model.problem?.let { Notice(problemText(it), isError = true) }
}

@Composable
private fun Choice(text: String, selected: Boolean, choose: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = choose),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(selected, onClick = null)
    Text(text)
}

@Composable
private fun Heading(text: String, style: TextStyle) = Text(text, Modifier.semantics { heading() }, style = style)

/** What an action led to. A screen reader says it without having to find it. */
@Composable
private fun Notice(text: String, isError: Boolean) = Text(
    text, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
)
