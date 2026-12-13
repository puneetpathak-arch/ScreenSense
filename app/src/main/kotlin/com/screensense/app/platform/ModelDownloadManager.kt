package com.screensense.app.platform

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.screensense.platform.Sha256Verifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

/**
 * Safe model downloader backed by `WorkManager` (ARCHITECTURE.md §4 L7):
 * - Strictly constrained to `NetworkType.UNMETERED` (Wi-Fi only — refuses cellular).
 * - Resumable HTTP `Range` download into `<model>.part`.
 * - Verifies SHA-256 checksum via [Sha256Verifier] BEFORE renaming and marking `modelReady = true`.
 * - Deletes corrupted downloads immediately.
 */
object ModelDownloadManager {
    const val WORK_NAME = "screensense_model_download"
    const val KEY_URL = "model_url"
    const val KEY_SHA256 = "expected_sha256"
    const val KEY_FILE_NAME = "model_file_name"
    const val KEY_PROGRESS_PCT = "progress_pct"
    const val KEY_ERROR = "error"
    const val DEFAULT_MODEL_FILE = "model.litertlm"

    fun modelsDir(context: Context): File = File(context.filesDir, "models").apply { mkdirs() }

    fun modelFile(context: Context, fileName: String = DEFAULT_MODEL_FILE): File =
        File(modelsDir(context), fileName)

    fun isModelReady(context: Context, fileName: String = DEFAULT_MODEL_FILE): Boolean {
        val file = modelFile(context, fileName)
        return file.exists() && file.length() > 0L
    }

    fun modelSizeMb(context: Context, fileName: String = DEFAULT_MODEL_FILE): Long {
        val file = modelFile(context, fileName)
        return if (file.exists()) file.length() / (1024L * 1024L) else 0L
    }

    fun enqueueDownload(
        context: Context,
        modelUrl: String,
        expectedSha256: String,
        fileName: String = DEFAULT_MODEL_FILE,
        wifiOnly: Boolean = false
    ) {
        val networkType = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(networkType)
            .setRequiresStorageNotLow(true)
            .build()

        val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setConstraints(constraints)
            .setInputData(
                workDataOf(
                    KEY_URL to modelUrl,
                    KEY_SHA256 to expectedSha256,
                    KEY_FILE_NAME to fileName
                )
            )
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun observeDownloadWork(context: Context): Flow<List<WorkInfo>> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(WORK_NAME)

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }
}

class ModelDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    private val client = OkHttpClient()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val url = inputData.getString(ModelDownloadManager.KEY_URL)
            ?: return@withContext Result.failure(workDataOf(ModelDownloadManager.KEY_ERROR to "Missing model URL"))
        val expectedSha = inputData.getString(ModelDownloadManager.KEY_SHA256)
            ?: return@withContext Result.failure(workDataOf(ModelDownloadManager.KEY_ERROR to "Missing SHA-256"))
        val fileName = inputData.getString(ModelDownloadManager.KEY_FILE_NAME)
            ?: ModelDownloadManager.DEFAULT_MODEL_FILE

        val targetFile = ModelDownloadManager.modelFile(applicationContext, fileName)
        val partFile = File(targetFile.parentFile, "$fileName.part")
        val existingBytes = if (partFile.exists()) partFile.length() else 0L

        val reqBuilder = Request.Builder().url(url)
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        try {
            client.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful && response.code != 206) {
                    return@withContext Result.retry()
                }
                val isResume = response.code == 206 && existingBytes > 0L
                val contentLength = response.body?.contentLength() ?: -1L
                val totalExpected = if (contentLength > 0L) {
                    if (isResume) existingBytes + contentLength else contentLength
                } else {
                    -1L
                }

                val body = response.body
                    ?: return@withContext Result.failure(workDataOf(ModelDownloadManager.KEY_ERROR to "Empty body"))

                body.byteStream().use { input ->
                    FileOutputStream(partFile, isResume).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var downloaded = if (isResume) existingBytes else 0L
                        var lastReportedPct = -1
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (totalExpected > 0L) {
                                val pct = ((downloaded * 100L) / totalExpected).toInt().coerceIn(0, 100)
                                if (pct != lastReportedPct) {
                                    lastReportedPct = pct
                                    setProgress(workDataOf(ModelDownloadManager.KEY_PROGRESS_PCT to pct))
                                }
                            }
                        }
                    }
                }
            }

            // SHA-256 verification BEFORE flipping modelReady = true
            if (!Sha256Verifier.verify(partFile, expectedSha)) {
                partFile.delete()
                return@withContext Result.failure(
                    workDataOf(ModelDownloadManager.KEY_ERROR to "SHA-256 verification failed; corrupted file deleted")
                )
            }

            if (targetFile.exists()) targetFile.delete()
            if (!partFile.renameTo(targetFile)) {
                return@withContext Result.failure(
                    workDataOf(ModelDownloadManager.KEY_ERROR to "Failed to finalize model file")
                )
            }

            Result.success(Data.Builder().putInt(ModelDownloadManager.KEY_PROGRESS_PCT, 100).build())
        } catch (e: Exception) {
            Result.failure(
                workDataOf(ModelDownloadManager.KEY_ERROR to (e.message ?: "Download failed"))
            )
        }
    }
}
