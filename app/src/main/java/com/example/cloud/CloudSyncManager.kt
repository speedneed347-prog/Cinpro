package com.example.cloud

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import com.example.data.ProductionEntitiesDao
import com.example.data.UploadTaskEntity
import com.example.security.KeystoreSecretManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

data class CloudSyncStatus(
    val configured: Boolean,
    val consentGranted: Boolean,
    val summary: String
)

class CloudSyncManager(
    private val context: Context,
    private val productionDao: ProductionEntitiesDao,
    private val secretManager: KeystoreSecretManager
) {
    val uploadTasks: Flow<List<UploadTaskEntity>> = productionDao.observeUploadTasks()

    fun saveBearerToken(token: String) {
        secretManager.saveSecret(KEY_CLOUD_TOKEN, token.trim())
    }

    fun getMaskedToken(): String = KeystoreSecretManager.maskSecretForDisplay(secretManager.readSecret(KEY_CLOUD_TOKEN))

    fun getStatus(endpointUrl: String, consent: Boolean): CloudSyncStatus {
        val validUrl = endpointUrl.startsWith("https://", ignoreCase = true)
        return when {
            !validUrl -> CloudSyncStatus(
                configured = false,
                consentGranted = consent,
                summary = "Not Configured — Offline Mode Active"
            )
            !consent -> CloudSyncStatus(
                configured = true,
                consentGranted = false,
                summary = "Configured (Uploads paused — user consent required)"
            )
            else -> CloudSyncStatus(
                configured = true,
                consentGranted = true,
                summary = "Ready ($endpointUrl)"
            )
        }
    }

    suspend fun enqueueOptionalUpload(
        mediaUri: Uri,
        isProxy: Boolean,
        endpointUrl: String,
        consent: Boolean,
        wifiOnly: Boolean,
        proxyOnly: Boolean
    ): String = withContext(Dispatchers.IO) {
        val status = getStatus(endpointUrl, consent)
        if (!status.configured || !status.consentGranted) {
            return@withContext status.summary
        }
        if (proxyOnly && !isProxy) {
            return@withContext "Skipped full-res upload (Proxy-Only sync policy active)"
        }
        val taskId = productionDao.upsertUploadTask(
            UploadTaskEntity(
                mediaUri = mediaUri.toString(),
                targetEndpoint = endpointUrl,
                uploadProxyOnly = proxyOnly,
                wifiOnly = wifiOnly,
                status = if (wifiOnly && !isOnWifi()) "WAITING_WIFI" else "QUEUED"
            )
        )
        if (wifiOnly && !isOnWifi()) {
            return@withContext "Task #$taskId queued (waiting for Wi-Fi)"
        }
        processSingleTask(
            UploadTaskEntity(
                id = taskId,
                mediaUri = mediaUri.toString(),
                targetEndpoint = endpointUrl,
                uploadProxyOnly = proxyOnly,
                wifiOnly = wifiOnly,
                status = "UPLOADING"
            )
        )
    }

    suspend fun retryPendingTasks(): Int = withContext(Dispatchers.IO) {
        0
    }

    private suspend fun processSingleTask(task: UploadTaskEntity): String {
        return try {
            val conn = (URL(task.targetEndpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 5000
                readTimeout = 10000
                setRequestProperty("Content-Type", "application/octet-stream")
                secretManager.readSecret(KEY_CLOUD_TOKEN)?.takeIf { it.isNotBlank() }?.let { tok ->
                    setRequestProperty("Authorization", "Bearer $tok")
                }
            }
            context.contentResolver.openInputStream(Uri.parse(task.mediaUri))?.use { input ->
                conn.outputStream.use { out -> input.copyTo(out) }
            }
            val code = conn.responseCode
            conn.disconnect()
            if (code in 200..299) {
                productionDao.upsertUploadTask(task.copy(status = "COMPLETED", progressPct = 100, lastError = null))
                "Uploaded to team endpoint ($code)"
            } else {
                productionDao.upsertUploadTask(task.copy(status = "FAILED", retryCount = task.retryCount + 1, lastError = "HTTP $code"))
                "Upload failed (HTTP $code)"
            }
        } catch (e: Exception) {
            productionDao.upsertUploadTask(task.copy(status = "RETRY_PENDING", retryCount = task.retryCount + 1, lastError = e.message))
            "Offline / endpoint unreachable — queued for retry"
        }
    }

    private fun isOnWifi(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    companion object {
        const val KEY_CLOUD_TOKEN = "cloud_bearer_token"
    }
}
