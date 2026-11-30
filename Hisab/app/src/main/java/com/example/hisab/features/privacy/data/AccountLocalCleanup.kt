package com.example.hisab.features.privacy.data

import com.example.hisab.data.db.HisabDatabase
import com.example.hisab.features.profile.data.LocalProfilePhotoStore
import com.example.hisab.util.TokenManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

interface AccountLocalCleanup { suspend fun erase(accountId: String) }
class DeviceAccountCleanup @Inject constructor(private val database: HisabDatabase, private val photos: LocalProfilePhotoStore,
    private val tokens: TokenManager, private val media: com.example.hisab.features.profile.data.MediaStore,
    private val push: com.example.hisab.features.notifications.PushState,
    private val session: com.example.hisab.util.SessionManager) : AccountLocalCleanup {
    override suspend fun erase(accountId: String) = withContext(Dispatchers.IO) {
        try {
            // The ledger table is a disposable, unscoped cache; other account profile rows remain intact.
            try { media.erase(accountId) } finally {
                try { database.hisabEntryDao().clearAll(); database.userDao().delete(accountId) }
                finally { photos.erase(accountId) }
            }
        } finally {
            try {
                if (tokens.clearForAccount(accountId) && session.currentUserId.value == accountId) session.expire()
            } finally { push.erase(accountId) }
        }
    }
}
