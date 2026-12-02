package com.group80.studyhub

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

const val EXTRA_GROUP_ID = "com.group80.studyhub.GROUP_ID"

// one screen for both create (no group id) and edit (group id given)
class StudyGroupFormActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val groupId = intent.getStringExtra(EXTRA_GROUP_ID)
        setStudyHubContent { modifier ->
            StudyGroupFormScreen(
                groupId = groupId,
                onBack = { finish() },
                onDone = {
                    setResult(RESULT_OK)
                    finish()
                },
                modifier = modifier
            )
        }
    }
}

@Composable
fun StudyGroupFormScreen(
    groupId: String?,
    onBack: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    val editing = groupId != null
    var courses by remember { mutableStateOf<List<Course>?>(null) }
    var initial by remember { mutableStateOf<StudyGroup?>(null) }
    var memberCount by remember { mutableIntStateOf(0) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(reloadKey) {
        courses = null
        initial = null
        loadError = null
        val coursesResult = CourseRepository.fetchAll()
        val groupResult = if (groupId != null) StudyGroupRepository.get(groupId) else null
        val countResult = if (groupId != null) StudyGroupRepository.memberCount(groupId) else null
        val profileRole = runCatching { StudyGroupRepository.currentProfile().role }
        val failure = coursesResult.exceptionOrNull()
            ?: groupResult?.exceptionOrNull()
            ?: countResult?.exceptionOrNull()
            ?: profileRole.exceptionOrNull()
        val group = groupResult?.getOrNull()
        when {
            failure != null -> loadError = failure.message ?: "Could not load"
            profileRole.getOrNull() != "STUDY_GROUP_LEADER" ->
                loadError = "Only Study Group Leaders can manage study groups"
            // leaders can only edit their own groups
            group != null && group.ownerId != StudyGroupRepository.currentUid() ->
                loadError = NotOwnerException().message
            else -> {
                courses = coursesResult.getOrThrow()
                initial = group
                memberCount = countResult?.getOrNull() ?: 0
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TextButton(onClick = onBack) { Text("Back") }
        Text(
            if (editing) "Edit study group" else "Create study group",
            style = MaterialTheme.typography.headlineMedium
        )

        val loadedCourses = courses
        when {
            loadError != null -> {
                Text("Could not load: $loadError", color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { reloadKey++ }) { Text("Retry") }
            }
            loadedCourses == null -> CircularProgressIndicator()
            loadedCourses.isEmpty() -> Text(
                "No courses exist yet. An administrator needs to add one first.",
                color = MaterialTheme.colorScheme.error
            )
            else -> StudyGroupForm(
                groupId = groupId,
                initial = initial,
                courses = loadedCourses,
                memberCount = memberCount,
                onDone = onDone
            )
        }
    }
}

@Composable
private fun StudyGroupForm(
    groupId: String?,
    initial: StudyGroup?,
    courses: List<Course>,
    memberCount: Int,
    onDone: () -> Unit
) {
    var name by rememberSaveable { mutableStateOf(initial?.name ?: "") }
    var description by rememberSaveable { mutableStateOf(initial?.description ?: "") }
    var courseId by rememberSaveable { mutableStateOf(initial?.courseId) }
    var meeting by rememberSaveable { mutableStateOf(initial?.meetingDetails ?: "") }
    var capacity by rememberSaveable { mutableStateOf(initial?.capacity?.toString() ?: "") }
    var active by rememberSaveable { mutableStateOf(initial?.active ?: true) }
    var errors by remember { mutableStateOf(StudyGroupFieldErrors()) }
    var serverError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val editing = groupId != null
    val selectedCourse = courses.firstOrNull { it.id == courseId }

    fun submit() {
        serverError = null
        errors = StudyGroupValidator.validate(
            name, description, selectedCourse != null, meeting, capacity, memberCount
        )
        val course = selectedCourse
        val cap = capacity.trim().toIntOrNull()
        if (errors.hasErrors || course == null || cap == null) return

        saving = true
        scope.launch {
            val result = if (groupId == null) {
                StudyGroupRepository.add(course, name, description, meeting, cap, active)
            } else {
                StudyGroupRepository.update(groupId, course, name, description, meeting, cap, active)
            }
            result
                .onSuccess {
                    saving = false
                    onDone()
                }
                .onFailure {
                    saving = false
                    serverError = it.message ?: "Could not save study group"
                }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = name,
            onValueChange = {
                name = it
                errors = errors.copy(name = null)
            },
            label = { Text("Group name") },
            singleLine = true,
            isError = errors.name != null,
            supportingText = { errors.name?.let { Text(it) } },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = description,
            onValueChange = {
                description = it
                errors = errors.copy(description = null)
            },
            label = { Text("Description (optional)") },
            minLines = 2,
            maxLines = 4,
            isError = errors.description != null,
            supportingText = { errors.description?.let { Text(it) } },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth()
        )
        DropdownField(
            label = "course",
            selected = selectedCourse?.let { "${it.code} – ${it.title}" },
            options = courses.map { "${it.code} – ${it.title}" },
            error = errors.course,
            onSelected = { index ->
                courseId = courses[index].id
                errors = errors.copy(course = null)
            }
        )
        OutlinedTextField(
            value = meeting,
            onValueChange = {
                meeting = it
                errors = errors.copy(meeting = null)
            },
            label = { Text("Meeting details (day, time, place)") },
            minLines = 2,
            maxLines = 3,
            isError = errors.meeting != null,
            supportingText = { errors.meeting?.let { Text(it) } },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = capacity,
            onValueChange = {
                capacity = it
                errors = errors.copy(capacity = null)
            },
            label = { Text("Capacity") },
            singleLine = true,
            isError = errors.capacity != null,
            supportingText = { errors.capacity?.let { Text(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(if (active) "Active (students can find it)" else "Inactive (hidden from students)")
            Switch(checked = active, onCheckedChange = { active = it })
        }

        serverError?.let {
            Text(it, color = MaterialTheme.colorScheme.error)
        }

        Button(
            onClick = { submit() },
            enabled = !saving,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                when {
                    saving && editing -> "Saving..."
                    saving -> "Creating..."
                    editing -> "Save changes"
                    else -> "Create study group"
                }
            )
        }
    }
}
