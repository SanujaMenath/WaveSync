package com.wavesync.app.ui.components

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/**
 * Lightweight, read-only description of the current audio output route for the
 * top-bar indicator. It observes Android audio device callbacks without
 * touching playback or service state.
 */
@Composable
fun rememberAudioOutputLabel(): String {
    val context = LocalContext.current
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    var label by remember { mutableStateOf(outputLabel(audioManager)) }

    DisposableEffect(audioManager) {
        if (audioManager == null) {
            return@DisposableEffect onDispose { }
        }
        val handler = Handler(Looper.getMainLooper())
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                label = outputLabel(audioManager)
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                label = outputLabel(audioManager)
            }
        }
        try {
            audioManager.registerAudioDeviceCallback(callback, handler)
        } catch (_: Exception) {
            // Device callbacks are best-effort UI polish only.
        }
        label = outputLabel(audioManager)
        onDispose {
            try {
                audioManager.unregisterAudioDeviceCallback(callback)
            } catch (_: Exception) {
            }
        }
    }
    return label
}

private fun outputLabel(audioManager: AudioManager?): String {
    val devices = try {
        audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.toList()
    } catch (_: Exception) {
        null
    } ?: return "SPEAKER"

    var hasBluetooth = false
    var hasUsb = false
    var hasWired = false

    for (device in devices) {
        when (device.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> hasBluetooth = true

            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE -> hasUsb = true

            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> hasWired = true

            else -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (device.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                        device.type == AudioDeviceInfo.TYPE_BLE_BROADCAST
                    ) {
                        hasBluetooth = true
                    }
                }
            }
        }
    }

    return when {
        hasBluetooth -> "BLUETOOTH"
        hasUsb -> "USB"
        hasWired -> "WIRED"
        else -> "SPEAKER"
    }
}
