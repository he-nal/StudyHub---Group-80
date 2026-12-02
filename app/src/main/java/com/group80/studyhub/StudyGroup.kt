package com.group80.studyhub

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.tasks.await
import kotlin.coroutines.cancellation.CancellationException

// db layout (other features read the same paths):
// studyGroups/{groupId}            -> the group (ownerId = leader's uid)
// groupRequests/{groupId}/{uid}    -> membership request (see MembershipRequest.kt)
// groupMembers/{groupId}/{uid}     -> true once a request is accepted

data class StudyGroup(
    val id: String,
    val name: String,
    val description: String,
    val courseId: String,
    val courseCode: String,
    val courseTitle: String,
    val categoryName: String,
    val meetingDetails: String,
    val capacity: Int,
    val active: Boolean,
    val ownerId: String,
    val ownerName: String,
    val createdAt: Long
)

data class StudyGroupFieldErrors(
    val name: String? = null,
    val description: String? = null,
    val course: String? = null,
    val meeting: String? = null,
    val capacity: String? = null
) {
    val hasErrors: Boolean
        get() = listOf(name, description, course, meeting, capacity).any { it != null }
}

object StudyGroupValidator {
    const val NAME_MIN = 2
    const val NAME_MAX = 60
    const val DESCRIPTION_MAX = 300
    const val MEETING_MIN = 3
    const val MEETING_MAX = 100
    const val CAPACITY_MAX = 100

    private val SPACES = Regex("\\s+")

    fun normalizeName(name: String): String = name.trim().replace(SPACES, " ")

    // memberCount: when editing, capacity can't drop below the people already in
    fun validate(
        name: String,
        description: String,
        hasCourse: Boolean,
        meeting: String,
        capacity: String,
        memberCount: Int = 0
    ): StudyGroupFieldErrors {
        val cleanName = normalizeName(name)
        val cleanDescription = description.trim()
        val cleanMeeting = meeting.trim()
        val cap = capacity.trim().toIntOrNull()
        return StudyGroupFieldErrors(
            name = when {
                cleanName.isEmpty() -> "Group name is required"
                cleanName.length < NAME_MIN -> "Name must be at least $NAME_MIN characters"
                cleanName.length > NAME_MAX -> "Name must be $NAME_MAX characters or fewer"
                else -> null
            },
            description = if (cleanDescription.length > DESCRIPTION_MAX) {
                "Description must be $DESCRIPTION_MAX characters or fewer"
            } else null,
            course = if (!hasCourse) "Choose a course" else null,
            meeting = when {
                cleanMeeting.isEmpty() -> "Meeting details are required"
                cleanMeeting.length < MEETING_MIN -> "Meeting details must be at least $MEETING_MIN characters"
                cleanMeeting.length > MEETING_MAX -> "Meeting details must be $MEETING_MAX characters or fewer"
                else -> null
            },
            capacity = when {
                capacity.isBlank() -> "Capacity is required"
                cap == null -> "Enter a whole number"
                cap < 1 -> "Capacity must be at least 1"
                cap > CAPACITY_MAX -> "Capacity must be $CAPACITY_MAX or fewer"
                cap < memberCount -> "Group already has $memberCount members"
                else -> null
            }
        )
    }
}

class NotOwnerException : Exception("You can only manage your own study groups")

// one accepted member, name/email come from their request (see fetchMembers)
data class GroupMember(
    val uid: String,
    val name: String,
    val email: String
)

// signed-in user's profile, read from users/{uid}
data class CurrentProfile(
    val uid: String,
    val name: String,
    val email: String,
    val role: String
)

object StudyGroupRepository {
    private val root = FirebaseDatabase.getInstance().reference
    private val groups = root.child("studyGroups")
    private val groupMembers = root.child("groupMembers")

    fun currentUid(): String =
        FirebaseAuth.getInstance().currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("You are not logged in")

    suspend fun currentProfile(): CurrentProfile {
        val uid = currentUid()
        val snap = root.child("users").child(uid).get().await()
        if (!snap.exists()) throw IllegalStateException("This account does not exist")
        return CurrentProfile(
            uid = uid,
            name = snap.child("firstName").getValue(String::class.java).orEmpty(),
            email = snap.child("email").getValue(String::class.java).orEmpty(),
            role = snap.child("role").getValue(String::class.java) ?: "STUDENT"
        )
    }

    // only leaders pass, returns the profile
    private suspend fun requireLeader(): CurrentProfile {
        val profile = currentProfile()
        if (profile.role != "STUDY_GROUP_LEADER") {
            throw IllegalStateException("Only Study Group Leaders can manage study groups")
        }
        return profile
    }

    // leader + owner of this group, otherwise nothing gets written
    private suspend fun requireOwner(groupId: String): StudyGroup {
        require(groupId.isNotBlank()) { "Missing group id" }
        val profile = requireLeader()
        val group = get(groupId).getOrThrow()
        if (group.ownerId != profile.uid) throw NotOwnerException()
        return group
    }

    private fun DataSnapshot.toGroup() = StudyGroup(
        id = key.orEmpty(),
        name = child("name").getValue(String::class.java).orEmpty(),
        description = child("description").getValue(String::class.java).orEmpty(),
        courseId = child("courseId").getValue(String::class.java).orEmpty(),
        courseCode = child("courseCode").getValue(String::class.java).orEmpty(),
        courseTitle = child("courseTitle").getValue(String::class.java).orEmpty(),
        categoryName = child("categoryName").getValue(String::class.java).orEmpty(),
        meetingDetails = child("meetingDetails").getValue(String::class.java).orEmpty(),
        capacity = child("capacity").getValue(Long::class.java)?.toInt() ?: 0,
        active = child("active").getValue(Boolean::class.java) ?: false,
        ownerId = child("ownerId").getValue(String::class.java).orEmpty(),
        ownerName = child("ownerName").getValue(String::class.java).orEmpty(),
        createdAt = child("createdAt").getValue(Long::class.java) ?: 0L
    )

    suspend fun fetchAll(): Result<List<StudyGroup>> = try {
        val snapshot = groups.get().await()
        Result.success(snapshot.children.map { it.toGroup() }.sortedBy { it.name.lowercase() })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    // what students can discover
    suspend fun fetchActive(): Result<List<StudyGroup>> =
        fetchAll().map { list -> list.filter { it.active } }

    // groups owned by the signed-in leader
    suspend fun fetchMine(): Result<List<StudyGroup>> = try {
        val uid = currentUid()
        Result.success(fetchAll().getOrThrow().filter { it.ownerId == uid })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun get(groupId: String): Result<StudyGroup> = try {
        require(groupId.isNotBlank()) { "Missing group id" }
        val snap = groups.child(groupId).get().await()
        if (!snap.exists()) throw IllegalStateException("This study group no longer exists")
        Result.success(snap.toGroup())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun memberCount(groupId: String): Result<Int> = try {
        require(groupId.isNotBlank()) { "Missing group id" }
        Result.success(groupMembers.child(groupId).get().await().childrenCount.toInt())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    // only the group's leader and its accepted members get the member list
    fun canSeeMembers(group: StudyGroup, uid: String, myStatus: RequestStatus?): Boolean =
        group.ownerId == uid || myStatus == RequestStatus.ACCEPTED

    // groupMembers only stores uid -> true, so the name and email are taken from
    // the accepted request at groupRequests/{groupId}/{uid}
    suspend fun fetchMembers(groupId: String): Result<List<GroupMember>> = try {
        require(groupId.isNotBlank()) { "Missing group id" }
        val uids = groupMembers.child(groupId).get().await().children.mapNotNull { it.key }
        val members = uids.map { uid ->
            val req = root.child("groupRequests").child(groupId).child(uid).get().await()
            GroupMember(
                uid = uid,
                name = req.child("studentName").getValue(String::class.java).orEmpty().ifBlank { "(no name)" },
                email = req.child("studentEmail").getValue(String::class.java).orEmpty()
            )
        }
        Result.success(members.sortedBy { it.name.lowercase() })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun add(
        course: Course,
        name: String,
        description: String,
        meetingDetails: String,
        capacity: Int,
        active: Boolean
    ): Result<StudyGroup> = try {
        val profile = requireLeader()
        require(capacity in 1..StudyGroupValidator.CAPACITY_MAX) { "Invalid capacity" }
        val cleanName = StudyGroupValidator.normalizeName(name)
        val cleanDescription = description.trim()
        val cleanMeeting = meetingDetails.trim()

        // new read so the linked course is there and its details are current
        val linked = CourseRepository.get(course.id).getOrThrow()

        val ref = groups.push()
        val now = System.currentTimeMillis()
        ref.setValue(
            mapOf(
                "name" to cleanName,
                "description" to cleanDescription,
                "courseId" to linked.id,
                "courseCode" to linked.code,
                "courseTitle" to linked.title,
                "categoryName" to linked.categoryName,
                "meetingDetails" to cleanMeeting,
                "capacity" to capacity,
                "active" to active,
                "ownerId" to profile.uid,
                "ownerName" to profile.name,
                "createdAt" to now
            )
        ).await()
        Result.success(
            StudyGroup(
                ref.key.orEmpty(), cleanName, cleanDescription, linked.id, linked.code, linked.title,
                linked.categoryName, cleanMeeting, capacity, active, profile.uid, profile.name, now
            )
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun update(
        id: String,
        course: Course,
        name: String,
        description: String,
        meetingDetails: String,
        capacity: Int,
        active: Boolean
    ): Result<StudyGroup> = try {
        val current = requireOwner(id)
        require(capacity in 1..StudyGroupValidator.CAPACITY_MAX) { "Invalid capacity" }
        val cleanName = StudyGroupValidator.normalizeName(name)
        val cleanDescription = description.trim()
        val cleanMeeting = meetingDetails.trim()

        // can't shrink below the members already accepted
        val members = memberCount(id).getOrThrow()
        if (capacity < members) throw IllegalStateException("Group already has $members members")

        val linked = CourseRepository.get(course.id).getOrThrow()

        groups.child(id).updateChildren(
            mapOf(
                "name" to cleanName,
                "description" to cleanDescription,
                "courseId" to linked.id,
                "courseCode" to linked.code,
                "courseTitle" to linked.title,
                "categoryName" to linked.categoryName,
                "meetingDetails" to cleanMeeting,
                "capacity" to capacity,
                "active" to active
            )
        ).await()
        Result.success(
            current.copy(
                name = cleanName, description = cleanDescription, courseId = linked.id,
                courseCode = linked.code, courseTitle = linked.title, categoryName = linked.categoryName,
                meetingDetails = cleanMeeting, capacity = capacity, active = active
            )
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun setActive(id: String, active: Boolean): Result<Boolean> = try {
        requireOwner(id)
        groups.child(id).child("active").setValue(active).await()
        Result.success(active)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    // one multi-path write: group + its requests + its members go together
    suspend fun delete(id: String): Result<Unit> = try {
        requireOwner(id)
        root.updateChildren(
            mapOf<String, Any?>(
                "studyGroups/$id" to null,
                "groupRequests/$id" to null,
                "groupMembers/$id" to null
            )
        ).await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
}
