package com.group80.studyhub

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

class StudyGroupDetailActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val groupId = intent.getStringExtra(EXTRA_GROUP_ID).orEmpty()
        setStudyHubContent { modifier ->
            StudyGroupDetailScreen(
                groupId = groupId,
                onBack = { finish() },
                onRequested = { setResult(RESULT_OK) },
                modifier = modifier
            )
        }
    }
}

private sealed interface GroupDetailState {
    data object Loading : GroupDetailState
    data class Error(val message: String) : GroupDetailState
    data class Loaded(
        val group: StudyGroup,
        val members: Int,
        val role: String,
        val myStatus: RequestStatus?,
        val memberList: List<GroupMember>? // null = this user isn't allowed to see it
    ) : GroupDetailState
}

@Composable
fun StudyGroupDetailScreen(
    groupId: String,
    onBack: () -> Unit,
    onRequested: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<GroupDetailState>(GroupDetailState.Loading) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var requesting by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(reloadKey, groupId) {
        state = GroupDetailState.Loading
        val groupResult = StudyGroupRepository.get(groupId)
        val countResult = StudyGroupRepository.memberCount(groupId)
        val profile = runCatching { StudyGroupRepository.currentProfile() }
        val failure = groupResult.exceptionOrNull() ?: countResult.exceptionOrNull() ?: profile.exceptionOrNull()
        if (failure != null) {
            state = GroupDetailState.Error(failure.message ?: "Could not load study group")
            return@LaunchedEffect
        }
        val role = profile.getOrThrow().role
        // only students have a request status
        val statusResult = if (role == "STUDENT") MembershipRequestRepository.statusFor(groupId) else null
        val statusFailure = statusResult?.exceptionOrNull()
        if (statusFailure != null) {
            state = GroupDetailState.Error(statusFailure.message ?: "Could not load request status")
            return@LaunchedEffect
        }
        val group = groupResult.getOrThrow()
        val myStatus = statusResult?.getOrNull()
        // member list: only for the group's leader and its accepted members
        val membersResult =
            if (StudyGroupRepository.canSeeMembers(group, profile.getOrThrow().uid, myStatus)) {
                StudyGroupRepository.fetchMembers(groupId)
            } else null
        val membersFailure = membersResult?.exceptionOrNull()
        state = if (membersFailure != null) {
            GroupDetailState.Error(membersFailure.message ?: "Could not load members")
        } else {
            GroupDetailState.Loaded(
                group = group,
                members = countResult.getOrThrow(),
                role = role,
                myStatus = myStatus,
                memberList = membersResult?.getOrNull()
            )
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp)
    ) {
        TextButton(onClick = onBack) { Text("Back") }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (val s = state) {
                is GroupDetailState.Loading ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                is GroupDetailState.Error ->
                    Text(
                        "Could not load study group: ${s.message}",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.align(Alignment.Center).padding(16.dp),
                        textAlign = TextAlign.Center
                    )
                is GroupDetailState.Loaded -> {
                    val group = s.group
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(group.name, style = MaterialTheme.typography.headlineMedium)
                        Text("${group.courseCode} – ${group.courseTitle}", style = MaterialTheme.typography.titleMedium)
                        HorizontalDivider()

                        GroupDetailRow("Description", group.description.ifBlank { "No description" })
                        GroupDetailRow("Meeting details", group.meetingDetails)
                        GroupDetailRow("Category", group.categoryName.ifBlank { "Not specified" })
                        GroupDetailRow("Capacity", "${s.members} of ${group.capacity} spots filled")
                        GroupDetailRow("Status", if (group.active) "Active" else "Inactive")
                        GroupDetailRow("Study group leader", group.ownerName.ifBlank { "Not specified" })

                        s.memberList?.let { list ->
                            HorizontalDivider()
                            Text("Members (${list.size})", style = MaterialTheme.typography.titleMedium)
                            if (list.isEmpty()) {
                                Text("No members yet.")
                            } else {
                                list.forEach { member ->
                                    Column {
                                        Text(member.name, style = MaterialTheme.typography.bodyLarge)
                                        if (member.email.isNotBlank()) {
                                            Text(member.email, style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        }

                        // request section is for students only
                        if (s.role == "STUDENT") {
                            HorizontalDivider()
                            when {
                                s.myStatus != null -> GroupDetailRow("Your request", s.myStatus.label)
                                !group.active -> Text("This group is not accepting requests right now.")
                                else -> Button(
                                    enabled = !requesting,
                                    onClick = {
                                        requesting = true
                                        actionError = null
                                        scope.launch {
                                            MembershipRequestRepository.request(groupId)
                                                .onSuccess {
                                                    onRequested()
                                                    reloadKey++
                                                }
                                                .onFailure {
                                                    actionError = it.message ?: "Could not send request"
                                                    if (it is DuplicateRequestException) reloadKey++
                                                }
                                            requesting = false
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(if (requesting) "Sending..." else "Request to join") }
                            }
                            actionError?.let {
                                Text(it, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupDetailRow(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}
