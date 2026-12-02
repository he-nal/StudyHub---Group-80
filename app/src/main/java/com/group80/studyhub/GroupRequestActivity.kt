package com.group80.studyhub

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

class GroupRequestsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val groupId = intent.getStringExtra(EXTRA_GROUP_ID).orEmpty()
        setStudyHubContent { modifier ->
            GroupRequestsScreen(groupId = groupId, onBack = { finish() }, modifier = modifier)
        }
    }
}

private sealed interface RequestsState {
    data object Loading : RequestsState
    data class Error(val message: String) : RequestsState
    data class Loaded(
        val group: StudyGroup,
        val members: Int,
        val requests: List<MembershipRequest>
    ) : RequestsState
}

@Composable
fun GroupRequestsScreen(
    groupId: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<RequestsState>(RequestsState.Loading) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var busyUid by remember { mutableStateOf<String?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(reloadKey, groupId) {
        state = RequestsState.Loading
        val groupResult = StudyGroupRepository.get(groupId)
        val pendingResult = MembershipRequestRepository.fetchPending(groupId)
        val countResult = StudyGroupRepository.memberCount(groupId)
        val failure = groupResult.exceptionOrNull()
            ?: pendingResult.exceptionOrNull()
            ?: countResult.exceptionOrNull()
        state = if (failure != null) {
            RequestsState.Error(failure.message ?: "Could not load requests")
        } else {
            RequestsState.Loaded(
                group = groupResult.getOrThrow(),
                members = countResult.getOrThrow(),
                requests = pendingResult.getOrThrow()
            )
        }
    }

    fun handle(request: MembershipRequest, accept: Boolean) {
        busyUid = request.studentId
        actionError = null
        scope.launch {
            val result = if (accept) {
                MembershipRequestRepository.accept(groupId, request.studentId)
            } else {
                MembershipRequestRepository.reject(groupId, request.studentId)
            }
            result
                .onSuccess { reloadKey++ }
                .onFailure {
                    actionError = it.message ?: "Could not update request"
                    reloadKey++
                }
            busyUid = null
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp)
    ) {
        TextButton(onClick = onBack) { Text("Back") }
        Text("Join requests", style = MaterialTheme.typography.headlineSmall)
        (state as? RequestsState.Loaded)?.let {
            Text(
                "${it.group.name} · ${it.members} of ${it.group.capacity} spots filled",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val title = if (state is RequestsState.Loaded)
                "Pending (${(state as RequestsState.Loaded).requests.size})"
            else "Pending"
            Text(title, style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { reloadKey++ }) { Text("Refresh") }
        }
        HorizontalDivider()

        actionError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp))
        }

        // full group: say so up front and turn Accept off (accept() checks again when saving)
        val full = (state as? RequestsState.Loaded)?.let { it.members >= it.group.capacity } ?: false
        if (full && actionError == null) {
            Text(
                "This group is full. Increase the capacity in Edit to accept more students.",
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(vertical = 8.dp)
            )
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (val s = state) {
                is RequestsState.Loading ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                is RequestsState.Error ->
                    Text(
                        "Could not load requests: ${s.message}",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.align(Alignment.Center).padding(16.dp),
                        textAlign = TextAlign.Center
                    )
                is RequestsState.Loaded ->
                    if (s.requests.isEmpty()) {
                        Text(
                            "No pending requests.",
                            modifier = Modifier.align(Alignment.Center).padding(16.dp),
                            textAlign = TextAlign.Center
                        )
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(s.requests, key = { it.studentId }) { request ->
                                ListItem(
                                    headlineContent = { Text(request.studentName) },
                                    supportingContent = {
                                        if (request.studentEmail.isNotBlank()) Text(request.studentEmail)
                                    },
                                    trailingContent = {
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            OutlinedButton(
                                                enabled = busyUid == null && !full,
                                                onClick = { handle(request, true) },
                                                modifier = Modifier.width(100.dp)
                                            ) { Text("Accept") }
                                            OutlinedButton(
                                                enabled = busyUid == null,
                                                onClick = { handle(request, false) },
                                                modifier = Modifier.width(100.dp)
                                            ) { Text("Reject", color = MaterialTheme.colorScheme.error) }
                                        }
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