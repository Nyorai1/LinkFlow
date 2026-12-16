package com.linkflow.downloader

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.*
import kotlinx.coroutines.launch
import java.net.URI
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {

    private val dao by lazy {
        DownloadDb.get(this).dao()
    }

    private val workManager by lazy {
        WorkManager.getInstance(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val shared = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()

        setContent {
            LinkFlowScreen(dao, workManager, shared)
        }
    }
}

@Composable
fun LinkFlowScreen(
    dao: DownloadDao,
    wm: WorkManager,
    sharedText: String
) {
    val downloads by dao.observeAll()
        .collectAsStateWithLifecycle(initialValue = emptyList())

    var links by remember {
        mutableStateOf(sharedText)
    }

    val scope = rememberCoroutineScope()

    val blue = Color(0xFF477BFF)
    val background = Color(0xFF0B1220)
    val panel = Color(0xFF151F30)

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = blue,
            background = background,
            surface = panel
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            ) {
                Spacer(Modifier.height(20.dp))

                Text(
                    "LINKFLOW",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Black,
                    color = Color.White
                )

                Text(
                    "Your downloads. One simple queue.",
                    color = Color.LightGray
                )

                Spacer(Modifier.height(22.dp))

                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = panel
                    ),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(Modifier.padding(14.dp)) {

                        Text(
                            "Add download links",
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(Modifier.height(10.dp))

                        OutlinedTextField(
                            value = links,
                            onValueChange = { links = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = {
                                Text("Paste URLs, one per line")
                            },
                            minLines = 3,
                            maxLines = 6
                        )

                        Spacer(Modifier.height(12.dp))

                        Button(
                            onClick = {
                                val urls = links
                                    .split(Regex("[\\s,]+"))
                                    .map { it.trim() }
                                    .filter {
                                        it.startsWith("https://") ||
                                        it.startsWith("http://")
                                    }
                                    .distinct()

                                scope.launch {
                                    urls.forEach { url ->
                                        val filename = try {
                                            URI(url).path
                                                .substringAfterLast("/")
                                                .takeIf {
                                                    it.isNotBlank()
                                                } ?: "download_${System.currentTimeMillis()}"
                                        } catch (e: Exception) {
                                            "download_${System.currentTimeMillis()}"
                                        }

                                        val id = dao.insert(
                                            DownloadItem(
                                                url = url,
                                                filename = filename
                                            )
                                        )

                                        enqueueDownload(wm, id)
                                    }

                                    links = ""
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("ADD TO QUEUE")
                        }
                    }
                }

                Spacer(Modifier.height(22.dp))

                Text(
                    "DOWNLOAD QUEUE (${downloads.size})",
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )

                Spacer(Modifier.height(10.dp))

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(downloads, key = { it.id }) { item ->

                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = panel
                            ),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp)
                            ) {
                                Text(
                                    item.filename,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )

                                Text(
                                    item.url,
                                    color = Color.LightGray,
                                    maxLines = 1,
                                    style = MaterialTheme.typography.bodySmall
                                )

                                Spacer(Modifier.height(10.dp))

                                LinearProgressIndicator(
                                    progress = {
                                        item.progress / 100f
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Spacer(Modifier.height(6.dp))

                                Text(
                                    "${item.progress}%  •  ${item.status}",
                                    color = Color(0xFF91B7FF)
                                )

                                if (!item.error.isNullOrBlank()) {
                                    Text(
                                        item.error,
                                        color = Color(0xFFFF9999)
                                    )
                                }

                                Row(
                                    horizontalArrangement =
                                        Arrangement.spacedBy(8.dp)
                                ) {
                                    if (item.status == "DOWNLOADING" ||
                                        item.status == "RETRYING"
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                wm.cancelUniqueWork(
                                                    "download-${item.id}"
                                                )
                                                scope.launch {
                                                    dao.setStatus(
                                                        item.id,
                                                        "PAUSED"
                                                    )
                                                }
                                            }
                                        ) {
                                            Text("Pause")
                                        }
                                    } else if (
                                        item.status != "COMPLETED"
                                    ) {
                                        Button(
                                            onClick = {
                                                enqueueDownload(
                                                    wm,
                                                    item.id
                                                )
                                            }
                                        ) {
                                            Text("Resume / Retry")
                                        }
                                    }

                                    TextButton(
                                        onClick = {
                                            wm.cancelUniqueWork(
                                                "download-${item.id}"
                                            )

                                            scope.launch {
                                                java.io.File(
                                                    applicationContext.filesDir,
                                                    "partials/${item.id}.part"
                                                ).delete()

                                                dao.delete(item.id)
                                            }
                                        }
                                    ) {
                                        Text("Remove")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun enqueueDownload(
    wm: WorkManager,
    id: Long
) {
    val request =
        OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(
                workDataOf("download_id" to id)
            )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(
                        NetworkType.CONNECTED
                    )
                    .build()
            )
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                15,
                TimeUnit.SECONDS
            )
            .build()

    wm.enqueueUniqueWork(
        "download-$id",
        ExistingWorkPolicy.REPLACE,
        request
    )
}
