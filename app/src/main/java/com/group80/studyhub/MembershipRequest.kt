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

object MembershipRequestRepository {
    private val requests = FirebaseDatabase.getInstance().reference.child("groupRequests")

    // the path is keyed by student uid, so one request per student per group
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

    // null = no request yet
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

    // signed-in student's status for each group, groups with no request are left out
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
}
