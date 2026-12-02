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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

class BrowseStudyGroupsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStudyHubContent { modifier ->
            BrowseStudyGroupsScreen(onBack = { finish() }, modifier = modifier)
        }
    }
}

private sealed interface BrowseState {
    data object Loading : BrowseState
    data class Error(val message: String) : BrowseState
    data class Loaded(
        val groups: List<StudyGroup>,
        val statuses: Map<String, RequestStatus>
    ) : BrowseState
}

private fun StudyGroup.matches(query: String): Boolean =
    query.isEmpty() ||
            courseCode.replace(" ", "").contains(query.replace(" ", ""), ignoreCase = true) ||
            courseTitle.contains(query, ignoreCase = true) ||
            categoryName.contains(query, ignoreCase = true)

// active groups + the student's own request status for each
@Composable
fun BrowseStudyGroupsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<BrowseState>(BrowseState.Loading) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var busyId by remember { mutableStateOf<String?>(null) } // group being requested
    var actionError by remember { mutableStateOf<String?>(null) }
    var showFilter by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<String?>(null) }

    // detail screen finishes with RESULT_OK after a request is sent, so refresh the statuses
    val detailLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) reloadKey++
    }

    LaunchedEffect(reloadKey) {
        state = BrowseState.Loading
        val groupsResult = StudyGroupRepository.fetchActive()
        val statusResult = groupsResult.getOrNull()
            ?.let { MembershipRequestRepository.statusesFor(it.map { g -> g.id }) }
        val failure = groupsResult.exceptionOrNull() ?: statusResult?.exceptionOrNull()
        state = if (failure != null) {
            BrowseState.Error(failure.message ?: "Could not load study groups")
        } else {
            BrowseState.Loaded(groupsResult.getOrThrow(), statusResult?.getOrNull() ?: emptyMap())
        }
    }

    if (showFilter) {
        val categories = (state as? BrowseState.Loaded)?.groups
            ?.map { it.categoryName }
            ?.filter { it.isNotBlank() }
            ?.distinct()
            ?.sorted()
            .orEmpty()
        val options = listOf("All categories") + categories
        AlertDialog(
            onDismissRequest = { showFilter = false },
            title = { Text("Search and filter") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text("Course code, title or category") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    DropdownField(
                        label = "category",
                        selected = category?.takeIf { it in categories } ?: "All categories",
                        options = options,
                        error = null,
                        onSelected = { index -> category = if (index == 0) null else options[index] }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showFilter = false }) { Text("Done") }
            },
            dismissButton = {
                TextButton(onClick = { query = ""; category = null }) { Text("Clear") }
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
            val title = if (state is BrowseState.Loaded)
                "Active groups (${(state as BrowseState.Loaded).groups.size})"
            else "Active groups"
            Text(title, style = MaterialTheme.typography.titleMedium)
            Row {
                TextButton(onClick = { showFilter = true }) {
                    Text(if (query.isNotBlank() || category != null) "Filter (on)" else "Filter")
                }
                TextButton(onClick = { reloadKey++ }) { Text("Refresh") }
            }
        }
        HorizontalDivider()

        actionError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp))
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (val s = state) {
                is BrowseState.Loading ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                is BrowseState.Error ->
                    Text(
                        "Could not load study groups: ${s.message}",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.align(Alignment.Center).padding(16.dp),
                        textAlign = TextAlign.Center
                    )
                is BrowseState.Loaded -> {
                    val visible = s.groups.filter {
                        (category == null || it.categoryName == category) && it.matches(query.trim())
                    }
                    if (s.groups.isEmpty()) {
                        Text(
                            "No active study groups yet.",
                            modifier = Modifier.align(Alignment.Center).padding(16.dp),
                            textAlign = TextAlign.Center
                        )
                    } else if (visible.isEmpty()) {
                        Text(
                            "No study groups match your search.",
                            modifier = Modifier.align(Alignment.Center).padding(16.dp),
                            textAlign = TextAlign.Center
                        )
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(visible, key = { it.id }) { group ->
                                val status = s.statuses[group.id]
                                ListItem(
                                    headlineContent = { Text(group.name) },
                                    supportingContent = {
                                        Text(
                                            "${group.courseCode} – ${group.courseTitle}\n" +
                                                    "${group.meetingDetails}\n" +
                                                    "Capacity ${group.capacity}"
                                        )
                                    },
                                    trailingContent = {
                                        if (status != null) {
                                            // one request per group, so just show where it stands
                                            Text(status.label, style = MaterialTheme.typography.labelLarge)
                                        } else {
                                            OutlinedButton(
                                                enabled = busyId == null,
                                                onClick = {
                                                    busyId = group.id
                                                    actionError = null
                                                    scope.launch {
                                                        MembershipRequestRepository.request(group.id)
                                                            .onSuccess { saved ->
                                                                val current = state
                                                                if (current is BrowseState.Loaded) {
                                                                    state = current.copy(
                                                                        statuses = current.statuses + (group.id to saved)
                                                                    )
                                                                }
                                                            }
                                                            .onFailure {
                                                                actionError = it.message ?: "Could not send request"
                                                                // maybe a request already exists, re-sync
                                                                if (it is DuplicateRequestException) reloadKey++
                                                            }
                                                        busyId = null
                                                    }
                                                }
                                            ) { Text("Request") }
                                        }
                                    },
                                    modifier = Modifier.clickable {
                                        detailLauncher.launch(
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
}