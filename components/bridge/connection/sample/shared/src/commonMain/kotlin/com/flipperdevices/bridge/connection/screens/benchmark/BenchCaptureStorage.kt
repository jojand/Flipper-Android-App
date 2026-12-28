package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.core.FlipperStorageProvider
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.BufferedSink

// The same limit as in the firmware
private const val MAX_SAMPLES_IN_LINE = 512
private const val CAPTURES_DIR = "bench_captures"

// Radio settings are fixed in bt_bench
private const val SUB_HEADER = "Filetype: Flipper SubGhz RAW File\n" +
    "Version: 1\n" +
    "Frequency: 433920000\n" +
    "Preset: FuriHalSubGhzPresetOok650Async\n" +
    "Protocol: RAW\n"

class BenchCaptureStorage @Inject constructor(
    private val storageProvider: FlipperStorageProvider
) {
    /**
     * @return path of the new file
     */
    suspend fun save(stream: BenchLiveStream): String = withContext(Dispatchers.IO) {
        val path = storageProvider.rootPath
            .resolve(CAPTURES_DIR)
            .resolve("live-${System.currentTimeMillis()}.sub")
        storageProvider.mkdirsParent(path)
        storageProvider.fileSystem.write(path) { writeSubFile(this, stream) }
        path.toString()
    }

    companion object {
        /**
         * The format can't describe a gap, samples around it just follow each other
         */
        fun writeSubFile(sink: BufferedSink, stream: BenchLiveStream) {
            sink.writeUtf8(SUB_HEADER)
            stream.segments.asSequence()
                .flatMap { it.samples.asSequence() }
                // The worker of Flipper starts with an empty sample
                .filter { it != 0 }
                .chunked(MAX_SAMPLES_IN_LINE)
                .forEach { line -> sink.writeUtf8(line.joinToString(" ", "RAW_Data: ", "\n")) }
        }
    }
}
