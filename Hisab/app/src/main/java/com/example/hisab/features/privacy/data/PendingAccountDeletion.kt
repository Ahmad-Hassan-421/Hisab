package com.example.hisab.features.privacy.data

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import androidx.work.*
import com.example.hisab.data.remote.api.HisabApiService
import com.google.gson.Gson
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

private const val LIFETIME = 7L * 86_400_000
internal data class PendingDeletion(val proof: String, val deadline: Long, val confirmed: Boolean = false)

/** Only local account IDs and random proofs are retained, never the password. Excluded from backups. */
@Singleton
class PendingAccountDeletion @Inject constructor(@ApplicationContext private val context: Context,
    private val api: HisabApiService, private val cleanup: AccountLocalCleanup) {
    private val storage = EncryptedSharedPreferences.create(context, "pending_account_deletion",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV, EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    private val gson = Gson()
    @Synchronized private fun read(owner: String): PendingDeletion? = storage.getString(owner, null)?.let {
        runCatching { gson.fromJson(it, PendingDeletion::class.java) }.getOrNull()
    }
    @Synchronized private fun save(owner: String, pending: PendingDeletion) {
        check(storage.edit().putString(owner, gson.toJson(pending)).commit())
    }
    @Synchronized private fun remove(owner: String) { check(storage.edit().remove(owner).commit()) }
    fun schedule() {
        if (storage.all.isEmpty()) return
        WorkManager.getInstance(context).enqueueUniqueWork("hisab-deletion-confirmation", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<AccountDeletionWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(30, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build())
    }
    suspend fun delete(input: DeleteAccountInput) = withContext(Dispatchers.IO) {
        var pending = read(input.accountId)?.takeIf { it.deadline > System.currentTimeMillis() || it.confirmed }
        if (pending != null && (pending.confirmed || api.accountDeletionStatus(DeletionStatusInput(pending.proof)).complete)) {
            save(input.accountId, pending.copy(confirmed = true))
            schedule()
            return@withContext
        }
        if (pending == null) pending = PendingDeletion(ByteArray(32).also { SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it.toInt() and 255) }, System.currentTimeMillis() + LIFETIME)
        save(input.accountId, pending)
        schedule()
        try {
            api.permanentlyDeleteAccount(input.copy(clientProof = pending.proof))
            save(input.accountId, pending.copy(confirmed = true))
        } catch (error: retrofit2.HttpException) {
            if (error.code() == 400) remove(input.accountId)
            throw error
        }
    }
    suspend fun reconcile(): Boolean = withContext(Dispatchers.IO) {
        var finished = true
        for (owner in storage.all.keys) {
            val pending = read(owner) ?: continue
            if (pending.confirmed || api.accountDeletionStatus(DeletionStatusInput(pending.proof)).complete) {
                save(owner, pending.copy(confirmed = true))
                cleanup.erase(owner)
                remove(owner)
            } else if (pending.deadline <= System.currentTimeMillis()) remove(owner)
            else finished = false
        }
        finished
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface AccountDeletionWorkerEntryPoint { fun pendingAccountDeletion(): PendingAccountDeletion }

class AccountDeletionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        if (EntryPointAccessors.fromApplication(applicationContext, AccountDeletionWorkerEntryPoint::class.java)
                .pendingAccountDeletion().reconcile()) Result.success() else Result.retry()
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { Result.retry() }
}
