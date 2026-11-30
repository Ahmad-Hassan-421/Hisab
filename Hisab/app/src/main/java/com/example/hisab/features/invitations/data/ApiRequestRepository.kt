package com.example.hisab.features.invitations.data

import com.example.hisab.data.remote.api.HisabApiService
import com.example.hisab.data.remote.api.CursorPage
import com.example.hisab.features.invitations.domain.HisabRequest
import com.example.hisab.features.invitations.domain.RequestRepository
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ApiRequestRepository @Inject constructor(
    private val api: HisabApiService,
    private val credentials: com.example.hisab.util.SessionCredentials
) : RequestRepository {
    override suspend fun sendRequest(receiverUniqueId: String, groupId: String): HisabRequest = com.example.hisab.util.withSessionSnapshot(credentials) {
        api.sendRequest(SendRequestRequest(receiverUniqueId, groupId)).toDomain()
    }

    override suspend fun getPendingRequests(receiverId: String): List<HisabRequest> =
        api.getPendingRequests(receiverId).map { it.toDomain() }

    override suspend fun getRequestsPage(receiverId: String, cursor: String?) = api.getRequestsPage(cursor).let { page ->
        CursorPage(page.items.map { it.toDomain() }, page.nextCursor)
    }

    override suspend fun acceptRequest(requestId: String): HisabRequest = com.example.hisab.util.withSessionSnapshot(credentials) {
        api.updateRequest(requestId, UpdateRequestRequest("accepted")).toDomain("accepted")
    }

    override suspend fun declineRequest(requestId: String): HisabRequest = com.example.hisab.util.withSessionSnapshot(credentials) {
        api.updateRequest(requestId, UpdateRequestRequest("declined")).toDomain("declined")
    }

    private fun HisabRequestDto.toDomain(defaultStatus: String = "pending") = HisabRequest(
        id = id,
        senderId = senderId,
        senderName = senderName,
        senderEmail = senderEmail.orEmpty(),
        senderProfilePicUrl = profilePictureUrl ?: senderProfilePicUrl.orEmpty(),
        profilePictureUrl = profilePictureUrl ?: senderProfilePicUrl,
        receiverId = receiverId,
        groupId = groupId,
        groupName = groupName,
        status = status ?: defaultStatus,
        invitationMessage = invitationMessage,
        createdAt = createdAt
    )
}
