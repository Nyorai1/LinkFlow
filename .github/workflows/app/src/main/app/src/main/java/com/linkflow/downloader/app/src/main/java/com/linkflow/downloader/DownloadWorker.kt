
package com.linkflow.downloader

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class DownloadWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    private val dao = DownloadDb.get(context).dao()

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    override suspend fun doWork(): Result =
        withContext(Dispatchers.IO) {

            val id = inputData.getLong("download_id", -1L)
            if (id < 0) return@withContext Result.failure()

            val item = dao.get(id)
                ?: return@withContext Result.failure()

            val folder = File(
                applicationContext.filesDir,
                "partials"
            ).apply { mkdirs() }

            val partial = File(folder, "$id.part")

            try {
                dao.setStatus(id, "DOWNLOADING")

                val offset = if (partial.exists()) {
                    partial.length()
                } else 0L

                val request = Request.Builder()
                    .url(item.url)
                    .header(
                        "User-Agent",
                        "LinkFlow Android Download Manager"
                    )
                    .apply {
                        if (offset > 0) {
                            header("Range", "bytes=$offset-")
                        }
                    }
                    .build()

                client.newCall(request).execute().use { response ->

                    if (response.code == 416) {
                        partial.delete()
                        dao.setStatus(id, "RETRYING")
                        return@withContext Result.retry()
                    }

                    if (!response.isSuccessful) {
                        val retry = response.code == 408 ||
                            response.code == 429 ||
                            response.code >= 500

                        dao.setStatus(
                            id,
                            if (retry) "RETRYING" else "FAILED",
                            "HTTP ${response.code}"
                        )

                        return@withContext if (retry) {
                            Result.retry()
                        } else Result.failure()
                    }

                    val body = response.body
                        ?: throw IOException("Empty response")

                    val append = offset > 0 &&
                        response.code == 206

                    if (!append) partial.delete()

                    val start = if (append) offset else 0L
                    val length = body.contentLength()
                    val total = if (length >= 0) {
                        start + length
                    } else -1L

                    body.byteStream().use { input ->
                        val output = File(
                            folder,
                            "$id.part"
                        )

                        java.io.FileOutputStream(
                            output,
                            append
                        ).buffered().use { out ->

                            val buffer = ByteArray(65536)
                            var downloaded = start
                            var lastUpdate = 0L

                            while (true) {
                                if (isStopped) {
                                    throw IOException("Stopped")
                                }

                                val count = input.read(buffer)
                                if (count == -1) break

                                out.write(buffer, 0, count)
                                downloaded += count

                                val now = System.currentTimeMillis()

                                if (now - lastUpdate > 700) {
                                    val progress =
                                        if (total > 0) {
                                            (downloaded * 100 / total)
                                                .toInt().coerceIn(0, 99)
                                        } else 0

                                    dao.setProgress(
                                        id,
                                        progress,
                                        downloaded,
                                        total
                                    )

                                    lastUpdate = now
                                }
                            }
                        }
                    }
                }

                val resolver =
                    applicationContext.contentResolver

                val values = ContentValues().apply {
                    put(
                        MediaStore.Downloads.DISPLAY_NAME,
                        item.filename
                    )
                    put(
                        MediaStore.Downloads.MIME_TYPE,
                        "application/octet-stream"
                    )
                    if (Build.VERSION.SDK_INT >= 29) {
                        put(
                            MediaStore.Downloads.RELATIVE_PATH,
                            "Download/LinkFlow"
                        )
                    }
                }

                val uri = resolver.insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    values
                ) ?: throw IOException("Cannot save file")

                try {
                    resolver.openOutputStream(uri)?.use { output ->
                        partial.inputStream().use { input ->
                            input.copyTo(output)
                        }
                    } ?: throw IOException("Cannot write file")
                } catch (e: Exception) {
                    resolver.delete(uri, null, null)
                    throw e
                }

                partial.delete()
                dao.complete(id, uri.toString())

                Result.success()

            } catch (e: Exception) {

                if (isStopped) {
                    dao.setStatus(id, "PAUSED")
                    Result.failure()
                } else {
                    dao.setStatus(
                        id,
                        "RETRYING",
                        e.message ?: "Network interrupted"
                    )
                    Result.retry()
                }
            }
        }
}
