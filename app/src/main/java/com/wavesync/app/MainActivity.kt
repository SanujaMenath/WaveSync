
package com.wavesync.app

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wavesync.app.audio.AudioFilePicker
import com.wavesync.app.ui.theme.WaveSyncTheme
import com.wavesync.app.audio.AudioDecoder

class MainActivity : ComponentActivity() {

    companion object {
        init {
            System.loadLibrary("wavesync")
        }
    }

    external fun stringFromJNI(): String
    external fun startAudioEngine(): Boolean
    external fun stopAudioEngine()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            WaveSyncTheme {
                var status by remember {
                    mutableStateOf("No song selected")
                }

                var selectedSong by remember {
                    mutableStateOf<Uri?>(null)
                }

                val filePicker = rememberLauncherForActivityResult(
                    contract = AudioFilePicker()
                ) { uri ->
                    if (uri != null) {
                        selectedSong = uri
                        contentResolver.takePersistableUriPermission(
                            uri,
                            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )

                        status = getFileName(uri)
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = stringFromJNI(),
                        style = MaterialTheme.typography.titleLarge
                    )

                    Spacer(modifier = Modifier.height(24.dp))

                    Button(onClick = {
                        filePicker.launch(Unit)
                    }) {
                        Text("Select Song")
                    }

                    Button(
                        onClick = {
                            val uri = selectedSong

                            if (uri == null) {
                                status = "Please select a song first"
                            } else {
                                status = "Decoding audio..."

                                Thread {
                                    val decoder = AudioDecoder()

                                    try {
                                        val prepared = decoder.prepare(this@MainActivity, uri)

                                        if (prepared) {
                                            val info = decoder.getAudioInfo()
                                            val samples = decoder.decodeNextChunk()

                                            runOnUiThread {
                                                status = if (samples != null) {
                                                    "$info\nDecoded PCM samples: ${samples.size}"
                                                } else {
                                                    "$info\nNo PCM samples received"
                                                }
                                            }
                                        } else {
                                            runOnUiThread {
                                                status = "Failed to prepare decoder"
                                            }
                                        }
                                    } catch (e: Exception) {
                                        runOnUiThread {
                                            status = "Decoding error: ${e.message}"
                                        }
                                    } finally {
                                        decoder.release()
                                    }
                                }.start()
                            }
                        }
                    ) {
                        Text("Test Audio Decoding")
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(text = status)

                    Spacer(modifier = Modifier.height(24.dp))

                    Button(
                        onClick = {
                            status = if (startAudioEngine()) {
                                "Test audio engine running"
                            } else {
                                "Failed to start audio engine"
                            }
                        }
                    ) {
                        Text("Start Audio Engine")
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedButton(onClick = {
                        stopAudioEngine()
                        status = "Audio engine stopped"
                    }) {
                        Text("Stop Audio Engine")
                    }
                }
            }
        }
    }

    private fun getFileName(uri: Uri): String {
        var name = "Unknown file"

        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) {
                    name = cursor.getString(index)
                }
            }
        }

        return name
    }
}
