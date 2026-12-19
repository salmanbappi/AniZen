// ANZ -->
package anizen.core.downloader.postprocess

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Unified post-processing muxer supporting fast binary concatenation for uniform
 * TS/fMP4 segments and `FFmpegKit` container remuxing (HLS/DASH multi-track).
 */
object StreamMuxer {

    private const val IO_BUFFER_BYTES = 64 * 1024

    fun concatenateBinary(partFiles: List<File>, outputFile: File) {
        val tmpOut = File(outputFile.parentFile, "${outputFile.name}.mux.tmp")
        tmpOut.delete()
        val buf = ByteArray(IO_BUFFER_BYTES)
        try {
            BufferedOutputStream(FileOutputStream(tmpOut), IO_BUFFER_BYTES).use { out ->
                for (part in partFiles) {
                    if (!part.exists() || part.length() <= 0L) continue
                    BufferedInputStream(FileInputStream(part), IO_BUFFER_BYTES).use { input ->
                        while (true) {
                            val n = input.read(buf)
                            if (n == -1) break
                            out.write(buf, 0, n)
                        }
                    }
                }
                out.flush()
            }
            outputFile.delete()
            if (!tmpOut.renameTo(outputFile)) {
                tmpOut.copyTo(outputFile, overwrite = true)
                tmpOut.delete()
            }
        } catch (e: Exception) {
            tmpOut.delete()
            throw e
        }
    }

    suspend fun remuxWithFfmpeg(
        inputFiles: List<File>,
        outputFile: File,
        extraArgs: List<String> = emptyList(),
    ) {
        val tmpOut = File(outputFile.parentFile, "${outputFile.name}.ffmpeg.tmp.mp4")
        tmpOut.delete()
        val args = buildList {
            add("-y")
            for (input in inputFiles) {
                add("-i")
                add(input.absolutePath)
            }
            add("-c")
            add("copy")
            addAll(extraArgs)
            add(tmpOut.absolutePath)
        }.toTypedArray()

        try {
            suspendCancellableCoroutine { cont ->
                val session = FFmpegKit.executeWithArgumentsAsync(args) { completed ->
                    if (!cont.isActive) return@executeWithArgumentsAsync
                    val rc = completed.getReturnCode()
                    if (ReturnCode.isSuccess(rc)) {
                        cont.resume(Unit)
                    } else {
                        cont.resumeWithException(
                            IOException("FFmpegKit mux failed ($rc): ${completed.getFailStackTrace()}"),
                        )
                    }
                }
                cont.invokeOnCancellation { session.cancel() }
            }
            outputFile.delete()
            if (!tmpOut.renameTo(outputFile)) {
                tmpOut.copyTo(outputFile, overwrite = true)
                tmpOut.delete()
            }
        } catch (e: Exception) {
            tmpOut.delete()
            throw e
        }
    }
}
// ANZ <--
