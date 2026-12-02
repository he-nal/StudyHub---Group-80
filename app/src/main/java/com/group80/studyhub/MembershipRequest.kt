package com.group80.studyhub

import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.tasks.await
import kotlin.coroutines.cancellation.CancellationException

enum class RequestStatus(val key: String, val label: String) {
    PENDING("PENDING", "Pending"),
    ACCEPTED("ACCEPTED", "Accepted"),
    REJECTED("REJECTED", "Rejected");

    companion object {
        fun fromKey(key: String?): RequestStatus = entries.firstOrNull { it.key == key } ?: PENDING
    }
}

// stored at groupRequests/{groupId}/{studentUid}
data class MembershipRequest(
    val groupId: String,
    val studentId: String,
    val studentName: String,
    val studentEmail: String,
    val status: RequestStatus,
    val createdAt: Long
)

class DuplicateRequestException : Exception("You have already requested to join this group")

class GroupFullException(members: Int, capacity: Int) : Exception(
    "This group is full ($members of $capacity spots filled). " +
        "Increase the capacity in Edit to accept more students."
)

object MembershipRequestRepository {
    private val root = FirebaseDatabase.getInstance().reference
    private val requests = root.child("groupRequests")

    // the path is keyed by student uid, so 1 per student per group
    suspend fun request(groupId: String): Result<RequestStatus> = try {
        require(groupId.isNotBlank()) { "Missing group id" }
        val profile = StudyGroupRepository.currentProfile()
        if (profile.role != "STUDENT") {
            throw IllegalStateException("Only students can request to join a study group")
        }
        val group = StudyGroupRepository.get(groupId).getOrThrow()
        if (!group.active) throw IllegalStateException("This study group is not accepting requests")

        val ref = requests.child(groupId).child(profile.uid)
        if (ref.get().await().exists()) throw DuplicateRequestException()

        ref.setValue(
            mapOf(
                "status" to RequestStatus.PENDING.key,
                "studentName" to profile.name,
                "studentEmail" to profile.email,
                "createdAt" to System.currentTimeMillis()
            )
        ).await()
        Result.success(RequestStatus.PENDING)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    // null
    suspend fun statusFor(groupId: String): Result<RequestStatus?> = try {
        require(groupId.isNotBlank()) { "Missing group id" }
        val uid = StudyGroupRepository.currentUid()
        val snap = requests.child(groupId).child(uid).get().await()
        Result.success(
            if (snap.exists()) RequestStatus.fromKey(snap.child("status").getValue(String::class.java)) else null
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun statusesFor(groupIds: List<String>): Result<Map<String, RequestStatus>> = try {
        val uid = StudyGroupRepository.currentUid()
        val map = mutableMapOf<String, RequestStatus>()
        groupIds.forEach { id ->
            val snap = requests.child(id).child(uid).get().await()
            if (snap.exists()) {
                map[id] = RequestStatus.fromKey(snap.child("status").getValue(String::class.java))
            }
        }
        Result.success(map)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private suspend fun requireGroupOwner(groupId: String): StudyGroup {
        require(groupId.isNotBlank()) { "Missing group id" }
        val profile = StudyGroupRepository.currentProfile()
        val group = StudyGroupRepository.get(groupId).getOrThrow()
        if (profile.role != "STUDY_GROUP_LEADER" || group.ownerId != profile.uid) throw NotOwnerException()
        return group
    }

    // pending rquests to the studyleader
    suspend fun fetchPending(groupId: String): Result<List<MembershipRequest>> = try {
        requireGroupOwner(groupId)
        val snapshot = requests.child(groupId).get().await()
        val list = snapshot.children.mapNotNull { child ->
            val status = RequestStatus.fromKey(child.child("status").getValue(String::class.java))
            if (status != RequestStatus.PENDING) {
                null
            } else {
                MembershipRequest(
                    groupId = groupId,
                    studentId = child.key.orEmpty(),
                    studentName = child.child("studentName").getValue(String::class.java).orEmpty()
                        .ifBlank { "(no name)" },
                    studentEmail = child.child("studentEmail").getValue(String::class.java).orEmpty(),
                    status = status,
                    createdAt = child.child("createdAt").getValue(Long::class.java) ?: 0L
                )
            }
        }.sortedBy { it.createdAt }
        Result.success(list)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    // marks the request accepted
    suspend fun accept(groupId: String, studentId: String): Result<Unit> = try {
        require(studentId.isNotBlank()) { "Missing student id" }
        val group = requireGroupOwner(groupId)

        val current = requests.child(groupId).child(studentId).get().await()
        if (!current.exists()) throw IllegalStateException("This request no longer exists")
        if (RequestStatus.fromKey(current.child("status").getValue(String::class.java)) != RequestStatus.PENDING) {
            throw IllegalStateException("This request was already handled")
        }

        val members = StudyGroupRepository.memberCount(groupId).getOrThrow()
        if (members >= group.capacity) throw GroupFullException(members, group.capacity)

        root.updateChildren(
            mapOf<String, Any?>(
                "groupRequests/$groupId/$studentId/status" to RequestStatus.ACCEPTED.key,
                "groupMembers/$groupId/$studentId" to true
            )
        ).await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun reject(groupId: String, studentId: String): Result<Unit> = try {
        require(studentId.isNotBlank()) { "Missing student id" }
        requireGroupOwner(groupId)

        val current = requests.child(groupId).child(studentId).get().await()
        if (!current.exists()) throw IllegalStateException("This request no longer exists")
        if (RequestStatus.fromKey(current.child("status").getValue(String::class.java)) != RequestStatus.PENDING) {
            throw IllegalStateException("This request was already handled")
        }

        requests.child(groupId).child(studentId).child("status").setValue(RequestStatus.REJECTED.key).await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
}