
package com.wavesync.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wavesync.app.ui.theme.WaveSyncTheme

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
                    mutableStateOf("Audio engine stopped")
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

                    Text(text = status)

                    Spacer(modifier = Modifier.height(24.dp))

                    Button(
                        onClick = {
                            status = if (startAudioEngine()) {
                                "Audio engine running"
                            } else {
                                "Failed to start audio engine"
                            }
                        }
                    ) {
                        Text("Start Audio Engine")
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedButton(
                        onClick = {
                            stopAudioEngine()
                            status = "Audio engine stopped"
                        }
                    ) {
                        Text("Stop Audio Engine")
                    }
                }
            }
        }
    }
}
