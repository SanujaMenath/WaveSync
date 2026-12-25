package com.wavesync.app.audio

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Abstraction over the native shared-mixer recording capture buffer.
 * Exactly one consumer (the recording worker) may call readCapturedSamples().
 */
interface MixCaptureSource {
    fun setCaptureEnabled(enabled: Boolean)
    fun clearCaptureBuffer()
    fun readCapturedSamples(dest: FloatArray, maxSamples: Int): Int
    fun droppedFrames(): Long
}

/**
 * Destination for interleaved 16-bit PCM WAV data. Only called from the
 * background recording worker, never from the audio callback.
 */
interface WavSink {
    fun begin()
    fun write(bytes: ByteArray, offset: Int, length: Int)
    fun finalizeRecording(dataBytes: Long)
    fun abort()
}

enum class RecordingState {
    IDLE,
    PREPARING,
    RECORDING,
    PAUSED,
    FINALIZING,
    ERROR
}

/**
 * Pure, thread-confined recording state machine used by the background worker.
 * Not thread-safe: all calls must be serialized on the recording worker thread.
 */
class MixRecordingCore(
    private val source: MixCaptureSource,
    private val sink: WavSink,
    private val sampleRate: Int = WavHeader.DEFAULT_SAMPLE_RATE,
    private val chunkSamples: Int = 8192
) {
    private val readBuffer = FloatArray(chunkSamples)
    private val pcmBuffer = ByteArray(chunkSamples * 2)

    private var started = false
    private var baseDroppedFrames = 0L

    var dataBytes: Long = 0L
        private set

    var framesWritten: Long = 0L
        private set

    var isPaused: Boolean = false
        private set

    val durationMs: Long
        get() = (framesWritten * 1000L) / sampleRate.toLong()

    fun totalDroppedFrames(): Long {
        return baseDroppedFrames + source.droppedFrames().coerceAtLeast(0L)
    }

    fun begin() {
        if (started) return

        source.setCaptureEnabled(false)
        source.clearCaptureBuffer()

        // begin() opens/truncates the output and writes the 44-byte placeholder.
        sink.begin()

        dataBytes = 0L
        framesWritten = 0L
        baseDroppedFrames = 0L
        isPaused = false
        started = true

        // Start capture only after the output is ready so no captured frames
        // are lost while the destination is being created.
        source.setCaptureEnabled(true)
    }

    /**
     * Reads at most one chunk of captured samples and writes it to the sink.
     * Returns bytes written (0 when the capture buffer is empty).
     */
    fun pump(): Int {
        if (!started || isPaused) return 0
        return readAndWriteChunk()
    }

    fun pause() {
        if (!started || isPaused) return

        // Disable capture first (native wait ensures any in-flight callback
        // capture write finishes), then flush every buffered frame to disk.
        source.setCaptureEnabled(false)
        drainAll()
        isPaused = true
    }

    fun resume() {
        if (!started || !isPaused) return

        // Preserve cumulative drop diagnostics across the native counter reset.
        baseDroppedFrames += source.droppedFrames().coerceAtLeast(0L)

        // Buffer is drained and capture is disabled; reset indices/counters and
        // re-enable capture. Resume never discards previously written audio.
        source.clearCaptureBuffer()
        source.setCaptureEnabled(true)
        isPaused = false
    }

    /**
     * Disables capture, flushes all remaining buffered frames, finalizes the
     * WAV header and closes the sink.
     */
    fun finish() {
        if (!started) return

        source.setCaptureEnabled(false)
        drainAll()

        sink.finalizeRecording(dataBytes)
        started = false
        isPaused = false
    }

    fun abort() {
        started = false
        isPaused = false
        try {
            source.setCaptureEnabled(false)
        } catch (_: Throwable) {
        }
        try {
            sink.abort()
        } catch (_: Throwable) {
        }
    }

    private fun drainAll() {
        while (true) {
            val written = readAndWriteChunk()
            if (written <= 0) break
        }
    }

    private fun readAndWriteChunk(): Int {
        val readCount = source.readCapturedSamples(readBuffer, chunkSamples)
        if (readCount <= 0) return 0

        // Native stereo reads are always frame aligned; round defensively so
        // an odd sample can never flip L/R alignment in the output file.
        val sampleCount = readCount - (readCount % 2)
        if (sampleCount <= 0) return 0

        val byteCount = Pcm16Converter.floatSamplesToPcm16(
            readBuffer,
            sampleCount,
            pcmBuffer,
            0
        )

        sink.write(pcmBuffer, 0, byteCount)

        dataBytes += byteCount.toLong()
        framesWritten += (sampleCount / 2).toLong()
        return byteCount
    }
}

/**
 * Adapter wiring the shared native mixer recording capture to [MixRecorder].
 */
class DeckControllerCaptureSource(
    private val deck: DeckController
) : MixCaptureSource {
    override fun setCaptureEnabled(enabled: Boolean) {
        deck.setRecordingCaptureEnabled(enabled)
    }

    override fun clearCaptureBuffer() {
        deck.clearRecordingBuffer()
    }

    override fun readCapturedSamples(dest: FloatArray, maxSamples: Int): Int {
        return deck.readRecordedSamples(dest, maxSamples)
    }

    override fun droppedFrames(): Long {
        return deck.getDroppedRecordedFrames()
    }
}

/**
 * DJ mix recorder.
 *
 * The native Oboe callback only writes final master stereo audio into its
 * bounded SPSC ring buffer. All reading, PCM conversion, file I/O, MediaStore
 * work and state transitions happen on a dedicated background worker thread.
 */
class MixRecorder(
    private val captureSource: MixCaptureSource
) {
    var state by mutableStateOf(RecordingState.IDLE)
        private set

    var durationMs by mutableLongStateOf(0L)
        private set

    var errorMessage by mutableStateOf<String?>(null)
        private set

    var droppedFrames by mutableLongStateOf(0L)
        private set

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var stopRequested = false

    @Volatile
    private var desiredPaused = false

    private var worker: Thread? = null

    @Synchronized
    fun start(context: Context) {
        val current = state
        if (current == RecordingState.PREPARING ||
            current == RecordingState.RECORDING ||
            current == RecordingState.PAUSED ||
            current == RecordingState.FINALIZING
        ) {
            return
        }

        val existingWorker = worker
        if (existingWorker != null && existingWorker.isAlive) {
            return
        }

        errorMessage = null
        durationMs = 0L
        droppedFrames = 0L
        stopRequested = false
        desiredPaused = false
        state = RecordingState.PREPARING

        val appContext = context.applicationContext
        val thread = Thread(
            { runWorker(appContext) },
            "WaveSync-Recorder"
        )
        worker = thread
        thread.start()
    }

    fun pause() {
        if (state == RecordingState.RECORDING) {
            desiredPaused = true
            state = RecordingState.PAUSED
        }
    }

    fun resume() {
        if (state == RecordingState.PAUSED) {
            desiredPaused = false
            state = RecordingState.RECORDING
        }
    }

    @Synchronized
    fun stop() {
        val current = state
        if (current == RecordingState.IDLE || current == RecordingState.ERROR) {
            return
        }

        stopRequested = true
        desiredPaused = false
        state = RecordingState.FINALIZING

        val thread = worker
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                // Wait for buffer flush + WAV header finalization.
                thread.join(5000L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    fun release() {
        stop()
    }

    private fun runWorker(context: Context) {
        var destination: Destination? = null
        var core: MixRecordingCore? = null
        var sink: WavSink? = null
        var finalized = false

        try {
            val dest = createDestination(context)
            destination = dest

            if (stopRequested) {
                cleanupDestination(context, dest)
                destination = null
                publishFinal(0L, 0L, null)
                return
            }

            val outputSink = createSink(context, dest)
            sink = outputSink

            val recordingCore = MixRecordingCore(captureSource, outputSink)
            core = recordingCore

            recordingCore.begin()

            mainHandler.post {
                if (state == RecordingState.PREPARING) {
                    state = RecordingState.RECORDING
                }
            }

            var lastProgressUpdateMs = 0L

            while (!stopRequested) {
                val paused = desiredPaused

                if (paused && !recordingCore.isPaused) {
                    recordingCore.pause()
                } else if (!paused && recordingCore.isPaused) {
                    recordingCore.resume()
                }

                if (!paused) {
                    while (!stopRequested && !desiredPaused) {
                        val bytes = recordingCore.pump()
                        if (bytes <= 0) break
                    }
                }

                val now = System.currentTimeMillis()
                if (now - lastProgressUpdateMs >= 100L) {
                    lastProgressUpdateMs = now
                    publishProgress(
                        recordingCore.durationMs,
                        recordingCore.totalDroppedFrames()
                    )
                }

                if (stopRequested) break

                try {
                    Thread.sleep(if (paused) 5L else 2L)
                } catch (_: InterruptedException) {
                    // Loop re-checks stopRequested.
                }
            }

            mainHandler.post {
                if (state != RecordingState.ERROR) {
                    state = RecordingState.FINALIZING
                }
            }

            // Disables capture, flushes every buffered frame, rewrites WAV
            // header with the final sizes and closes the output.
            recordingCore.finish()

            markDestinationPublished(context, dest)
            finalized = true

            val finalDuration = recordingCore.durationMs
            val finalDropped = recordingCore.totalDroppedFrames()

            publishFinal(finalDuration, finalDropped, null)
        } catch (t: Throwable) {
            try {
                core?.abort()
            } catch (_: Throwable) {
            }
            try {
                sink?.abort()
            } catch (_: Throwable) {
            }
            if (!finalized) {
                destination?.let { cleanupDestination(context, it) }
            }

            val reason = t.message?.takeIf { it.isNotBlank() }
                ?: t::class.java.simpleName

            mainHandler.post {
                errorMessage = "Recording failed: $reason"
                state = RecordingState.ERROR
            }
        }
    }

    private fun publishProgress(duration: Long, dropped: Long) {
        mainHandler.post {
            if (state == RecordingState.RECORDING ||
                state == RecordingState.PAUSED
            ) {
                durationMs = duration
                droppedFrames = dropped
            }
        }
    }

    private fun publishFinal(duration: Long, dropped: Long, error: String?) {
        mainHandler.post {
            durationMs = duration
            droppedFrames = dropped
            errorMessage = error
            state = if (error == null) {
                RecordingState.IDLE
            } else {
                RecordingState.ERROR
            }
        }
    }

    // ------------------------------------------------------------------
    // Destination / sink management (worker thread only)
    // ------------------------------------------------------------------

    private data class Destination(
        val uri: Uri?,
        val file: File?
    )

    private fun createDestination(context: Context): Destination {
        val timestamp = SimpleDateFormat(
            "yyyyMMdd_HHmmss_SSS",
            Locale.US
        ).format(Date())

        val fileName = "WaveSync_Mix_$timestamp.wav"
        val title = "WaveSync Mix $timestamp"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/x-wav")
                put(MediaStore.Audio.Media.TITLE, title)
                put(
                    MediaStore.Audio.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_MUSIC}/WaveSync"
                )
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }

            val collection = MediaStore.Audio.Media.getContentUri(
                MediaStore.VOLUME_EXTERNAL_PRIMARY
            )

            val uri = try {
                resolver.insert(collection, values)
            } catch (e: Exception) {
                throw IOException("Unable to create MediaStore entry", e)
            } ?: throw IOException("MediaStore insert returned null")

            return Destination(uri = uri, file = null)
        }

        // Legacy external storage fallback (API 26-28): write to public Music
        // directory and register with MediaStore via MediaScannerConnection.
        val dir = File(
            Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_MUSIC
            ),
            "WaveSync"
        )

        if (!dir.exists() && !dir.mkdirs()) {
            throw IOException("Unable to create recordings directory")
        }

        val file = File(dir, fileName)
        if (file.exists()) {
            throw IOException("Recording file already exists: $fileName")
        }

        return Destination(uri = null, file = file)
    }

    private fun createSink(context: Context, destination: Destination): WavSink {
        val uri = destination.uri
        if (uri != null) {
            return MediaStoreWavSink(context.contentResolver, uri)
        }
        val file = destination.file
            ?: throw IOException("Recording destination is missing")
        return FileWavSink(file)
    }

    private fun markDestinationPublished(context: Context, destination: Destination) {
        val uri = destination.uri
        if (uri != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.IS_PENDING, 0)
                }
                val updated = try {
                    context.contentResolver.update(uri, values, null, null)
                } catch (e: Exception) {
                    throw IOException("Failed to publish recording", e)
                }
                if (updated <= 0) {
                    throw IOException("Failed to publish MediaStore recording")
                }
            }
            return
        }

        val file = destination.file ?: return
        try {
            MediaScannerConnection.scanFile(
                context,
                arrayOf(file.absolutePath),
                arrayOf("audio/x-wav"),
                null
            )
        } catch (_: Exception) {
            // The file is still valid even if media scanning fails.
        }
    }

    private fun cleanupDestination(context: Context, destination: Destination) {
        val uri = destination.uri
        if (uri != null) {
            try {
                context.contentResolver.delete(uri, null, null)
            } catch (_: Exception) {
            }
            return
        }

        val file = destination.file
        if (file != null) {
            try {
                if (file.exists()) file.delete()
            } catch (_: Exception) {
            }
        }
    }
}

private fun writeFully(channel: FileChannel, buffer: ByteBuffer) {
    while (buffer.hasRemaining()) {
        val written = channel.write(buffer)
        if (written <= 0) {
            throw IOException("Short write while writing recording")
        }
    }
}

private class MediaStoreWavSink(
    private val resolver: ContentResolver,
    private val uri: Uri
) : WavSink {
    private var descriptor: ParcelFileDescriptor? = null
    private var stream: FileOutputStream? = null
    private var channel: FileChannel? = null

    override fun begin() {
        val pfd = resolver.openFileDescriptor(uri, "rw")
            ?: throw IOException("Unable to open recording output")

        descriptor = pfd

        val fos = try {
            FileOutputStream(pfd.fileDescriptor)
        } catch (e: Exception) {
            try {
                pfd.close()
            } catch (_: Exception) {
            }
            descriptor = null
            throw IOException("Unable to open recording stream", e)
        }

        stream = fos
        val ch = fos.channel
        channel = ch

        writeFully(ch, ByteBuffer.wrap(ByteArray(WavHeader.HEADER_SIZE)))
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        val ch = channel ?: throw IOException("Recording sink is not open")
        writeFully(ch, ByteBuffer.wrap(bytes, offset, length))
    }

    override fun finalizeRecording(dataBytes: Long) {
        val ch = channel ?: throw IOException("Recording sink is not open")

        val header = WavHeader.build(dataBytes)
        ch.position(0L)
        writeFully(ch, ByteBuffer.wrap(header))

        try {
            ch.force(false)
        } catch (_: Exception) {
            // Some content providers do not support fsync; writes are flushed
            // when the stream/channel closes below.
        }

        closeResources()
    }

    override fun abort() {
        closeResources()
    }

    private fun closeResources() {
        try {
            channel?.close()
        } catch (_: Exception) {
        }
        channel = null

        try {
            stream?.close()
        } catch (_: Exception) {
        }
        stream = null

        try {
            descriptor?.close()
        } catch (_: Exception) {
        }
        descriptor = null
    }
}

private class FileWavSink(
    private val file: File
) : WavSink {
    private var randomAccessFile: RandomAccessFile? = null
    private var channel: FileChannel? = null

    override fun begin() {
        val raf = try {
            RandomAccessFile(file, "rw")
        } catch (e: Exception) {
            throw IOException("Unable to create recording file", e)
        }
        raf.setLength(0L)
        randomAccessFile = raf
        val ch = raf.channel
        channel = ch
        writeFully(ch, ByteBuffer.wrap(ByteArray(WavHeader.HEADER_SIZE)))
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        val ch = channel ?: throw IOException("Recording sink is not open")
        writeFully(ch, ByteBuffer.wrap(bytes, offset, length))
    }

    override fun finalizeRecording(dataBytes: Long) {
        val ch = channel ?: throw IOException("Recording sink is not open")

        val header = WavHeader.build(dataBytes)
        ch.position(0L)
        writeFully(ch, ByteBuffer.wrap(header))

        try {
            ch.force(false)
        } catch (_: Exception) {
        }

        closeResources()
    }

    override fun abort() {
        closeResources()
    }

    private fun closeResources() {
        try {
            channel?.close()
        } catch (_: Exception) {
        }
        channel = null

        try {
            randomAccessFile?.close()
        } catch (_: Exception) {
        }
        randomAccessFile = null
    }
}
