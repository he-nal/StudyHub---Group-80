package com.group80.studyhub

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

class MyStudyGroupsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStudyHubContent { modifier ->
            MyStudyGroupsScreen(onBack = { finish() }, modifier = modifier)
        }
    }
}

private sealed interface MyGroupsState {
    data object Loading : MyGroupsState
    data class Error(val message: String) : MyGroupsState
    data class Loaded(val groups: List<StudyGroup>) : MyGroupsState
}

@Composable
fun MyStudyGroupsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<MyGroupsState>(MyGroupsState.Loading) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var busyId by remember { mutableStateOf<String?>(null) } // group whose active switch is saving
    var actionError by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<StudyGroup?>(null) }
    var deleting by remember { mutableStateOf(false) }

    // form finishes with RESULT_OK after create/edit, so reload
    val formLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) reloadKey++
    }

    LaunchedEffect(reloadKey) {
        state = MyGroupsState.Loading
        StudyGroupRepository.fetchMine()
            .onSuccess { state = MyGroupsState.Loaded(it) }
            .onFailure { state = MyGroupsState.Error(it.message ?: "Could not load study groups") }
    }

    pendingDelete?.let { group ->
        AlertDialog(
            onDismissRequest = { if (!deleting) pendingDelete = null },
            title = { Text("Delete study group?") },
            text = {
                Text(
                    "\"${group.name}\" and all of its requests and members will be " +
                            "permanently deleted. This can't be undone."
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !deleting,
                    onClick = {
                        deleting = true
                        actionError = null
                        scope.launch {
                            StudyGroupRepository.delete(group.id)
                                .onSuccess { reloadKey++ }
                                .onFailure {
                                    actionError = it.message ?: "Could not delete study group"
                                    reloadKey++
                                }
                            deleting = false
                            pendingDelete = null
                        }
                    }
                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(enabled = !deleting, onClick = { pendingDelete = null }) { Text("Cancel") }
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp)
    ) {
        TextButton(onClick = onBack) { Text("Back") }
        Text("Study groups", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val title = if (state is MyGroupsState.Loaded)
                "My groups (${(state as MyGroupsState.Loaded).groups.size})"
            else "My groups"
            Text(title, style = MaterialTheme.typography.titleMedium)

            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { reloadKey++ }) { Text("Refresh") }
                Button(
                    onClick = {
                        formLauncher.launch(Intent(context, StudyGroupFormActivity::class.java))
                    },
                    enabled = state is MyGroupsState.Loaded
                ) { Text("Create") }
            }
        }
        HorizontalDivider()

        actionError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp))
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (val s = state) {
                is MyGroupsState.Loading ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                is MyGroupsState.Error ->
                    Text(
                        "Could not load study groups: ${s.message}",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.align(Alignment.Center).padding(16.dp),
                        textAlign = TextAlign.Center
                    )
                is MyGroupsState.Loaded ->
                    if (s.groups.isEmpty()) {
                        Text(
                            "You haven't created a study group yet.\nTap \"Create\" to start one.",
                            modifier = Modifier.align(Alignment.Center).padding(16.dp),
                            textAlign = TextAlign.Center
                        )
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(s.groups, key = { it.id }) { group ->
                                ListItem(
                                    headlineContent = { Text(group.name) },
                                    supportingContent = {
                                        Text(
                                            "${group.courseCode} – ${group.courseTitle}\n" +
                                                    "${group.meetingDetails}\n" +
                                                    "Capacity ${group.capacity} · " +
                                                    if (group.active) "Active" else "Inactive"
                                        )
                                    },
                                    trailingContent = {
                                        // stacked like the course list buttons
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            OutlinedButton(
                                                onClick = {
                                                    context.startActivity(
                                                        Intent(context, GroupRequestsActivity::class.java)
                                                            .putExtra(EXTRA_GROUP_ID, group.id)
                                                    )
                                                },
                                                modifier = Modifier.width(110.dp)
                                            ) { Text("Requests") }
                                            OutlinedButton(
                                                onClick = {
                                                    formLauncher.launch(
                                                        Intent(context, StudyGroupFormActivity::class.java)
                                                            .putExtra(EXTRA_GROUP_ID, group.id)
                                                    )
                                                },
                                                modifier = Modifier.width(110.dp)
                                            ) { Text("Edit") }
                                            OutlinedButton(
                                                enabled = busyId != group.id,
                                                onClick = {
                                                    busyId = group.id
                                                    actionError = null
                                                    scope.launch {
                                                        StudyGroupRepository.setActive(group.id, !group.active)
                                                            .onSuccess { saved ->
                                                                // update just this row
                                                                val current = state
                                                                if (current is MyGroupsState.Loaded) {
                                                                    state = current.copy(
                                                                        groups = current.groups.map {
                                                                            if (it.id == group.id) it.copy(active = saved) else it
                                                                        }
                                                                    )
                                                                }
                                                            }
                                                            .onFailure {
                                                                actionError = it.message ?: "Could not update study group"
                                                            }
                                                        busyId = null
                                                    }
                                                },
                                                modifier = Modifier.width(110.dp)
                                            ) { Text(if (group.active) "Deactivate" else "Activate") }
                                            OutlinedButton(
                                                onClick = { pendingDelete = group },
                                                modifier = Modifier.width(110.dp)
                                            ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                                        }
                                    },
                                    modifier = Modifier.clickable {
                                        context.startActivity(
                                            Intent(context, StudyGroupDetailActivity::class.java)
                                                .putExtra(EXTRA_GROUP_ID, group.id)
                                        )
                                    }
                                )
                                HorizontalDivider()
                            }
                        }
                    }
            }
        }
    }
}