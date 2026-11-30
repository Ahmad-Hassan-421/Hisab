package com.example.hisab.features.ledger.data

import com.example.hisab.data.db.HisabEntry
import com.example.hisab.data.db.HisabEntryDao
import com.example.hisab.data.remote.api.HisabApiService
import com.example.hisab.data.remote.api.CursorPage
import com.example.hisab.data.db.User
import com.example.hisab.features.ledger.domain.HisabRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ApiHisabRepository @Inject constructor(
    private val api: HisabApiService,
    private val hisabEntryDao: HisabEntryDao,
    private val credentials: com.example.hisab.util.SessionCredentials
) : HisabRepository {
    private val cacheUpdates = Mutex()

    override suspend fun getOverview(groupId: String) = api.getLedgerOverview(groupId)
    override suspend fun getEntry(groupId: String, entryId: String) = api.getEntry(entryId, groupId).toEntity()

    override suspend fun getEntriesPage(groupId: String, cursor: String?, kind: String, otherUserId: String?) =
        api.getEntriesPage(groupId, cursor, kind, otherUserId).let { page ->
            CursorPage(page.items.map { it.toEntity() }, page.nextCursor, page.revision)
        }

    override suspend fun getMembersPage(groupId: String, cursor: String?) = api.getMembersPage(groupId, cursor).let { page ->
        CursorPage(page.items.map { dto -> User(dto.id, dto.name, dto.email, dto.profilePicUrl.orEmpty(),
            dto.themePreference ?: "system", dto.role ?: "user", dto.uniqueId.orEmpty(),
            dto.createdAt ?: 0, dto.updatedAt ?: 0) }, page.nextCursor)
    }

    override suspend fun getSuggestedMembersPage(groupId: String, cursor: String?) = api.getSuggestedMembersPage(groupId, cursor).let { page ->
        CursorPage(page.items.map { dto -> User(dto.id, dto.name, dto.email, dto.profilePicUrl.orEmpty(),
            dto.themePreference ?: "system", dto.role ?: "user", dto.uniqueId.orEmpty(),
            dto.createdAt ?: 0, dto.updatedAt ?: 0) }, page.nextCursor)
    }

    override fun getAllEntries(): Flow<List<HisabEntry>> = hisabEntryDao.getAllEntries()

    override fun getEntriesForGroup(groupId: String): Flow<List<HisabEntry>> {
        return hisabEntryDao.getEntriesForGroup(groupId)
    }

    override suspend fun createHisabEntry(entry: HisabEntry) = com.example.hisab.util.withSessionSnapshot(credentials) { cacheUpdates.withLock {
        hisabEntryDao.insert(api.createEntry(entry.toRequest()).toEntity())
    } }

    override suspend fun createBatchEntries(entries: List<HisabEntry>) = com.example.hisab.util.withSessionSnapshot(credentials) { cacheUpdates.withLock {
        val requests = entries.map { it.toRequest() }
        val dtos = api.createBatchEntries(CreateBatchEntryRequest(requests))
        hisabEntryDao.insertAll(dtos.map { it.toEntity() })
    } }

    override suspend fun splitExpense(groupId: String, amount: Double, description: String, operationId: String,
        membershipHash: String, actorId: String) {
        com.example.hisab.util.withSessionSnapshot(credentials) {
            api.splitExpense(SplitExpenseRequest(groupId, amount, description, operationId, membershipHash), actorId)
        }
    }

    override suspend fun recordRepayments(groupId: String, creditorId: String, amounts: Map<String, Double>, description: String,
        operationId: String, actorId: String) {
        com.example.hisab.util.withSessionSnapshot(credentials) {
            api.recordRepayments(RepaymentCommand(groupId, creditorId, amounts, description, operationId), actorId)
        }
    }
    
    override suspend fun syncGroupEntries(groupId: String) = com.example.hisab.util.withSessionSnapshot(credentials) { cacheUpdates.withLock {
        val entries = api.getEntries(groupId).map { it.toEntity() }
        hisabEntryDao.replaceGroupEntries(groupId, entries)
    } }
    
    override suspend fun clearGroupEntries(groupId: String) = com.example.hisab.util.withSessionSnapshot(credentials) { cacheUpdates.withLock {
        api.clearGroupEntries(groupId)
        hisabEntryDao.deleteEntriesForGroup(groupId)
    } }

    private fun HisabEntry.toRequest() = CreateEntryRequest(groupId, debtorId, creditorId, amount, description, id, type)

    private fun HisabEntryDto.toEntity() = HisabEntry(id, groupId, debtorId, creditorId, amount, description.orEmpty(), timestamp, type)
}
