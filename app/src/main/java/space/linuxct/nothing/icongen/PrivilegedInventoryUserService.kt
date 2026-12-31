package space.linuxct.nothing.icongen

import android.util.Log
import androidx.annotation.Keep
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@Keep
class PrivilegedInventoryUserService : IPrivilegedInventoryService.Stub() {
    override fun queryLauncherComponents(userId: Int): String =
        runShellCommand(LauncherInventoryShellProtocol.componentCommand(userId))

    override fun queryPackageApkPaths(userId: Int, packageNames: Array<out String>): String {
        val result = StringBuilder()
        for (command in LauncherInventoryShellProtocol.packagePathCommands(userId, packageNames.toList())) {
            if (result.isNotEmpty()) result.append('\n')
            result.append(runShellCommand(command))
        }
        return result.toString()
    }

    override fun destroy() {
        System.exit(0)
    }

    private fun runShellCommand(command: String): String {
        val process = ProcessBuilder("/system/bin/sh", "-c", command)
            .redirectErrorStream(true)
            .start()
        val output = ByteArrayOutputStream()
        val readerFailure = AtomicReference<IOException?>()
        val reader = Thread({
            try {
                process.inputStream.use { input ->
                    val buffer = ByteArray(1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (output.size() + count > MAX_RESPONSE_BYTES) {
                            throw IOException("The launcher inventory response was too large.")
                        }
                        output.write(buffer, 0, count)
                    }
                }
            } catch (error: IOException) {
                readerFailure.set(error)
                process.destroyForcibly()
            }
        }, "IconGen-inventory-output").apply { isDaemon = true; start() }
        try {
            if (!process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                throw IOException("The launcher inventory query timed out.")
            }
            reader.join(1_000)
            if (reader.isAlive) {
                process.inputStream.close()
                reader.join(1_000)
                if (reader.isAlive) throw IOException("The launcher inventory response stream did not close.")
            }
            readerFailure.get()?.let { throw it }
            if (process.exitValue() != 0) {
                val details = output.toString(Charsets.UTF_8.name()).take(512)
                throw IOException("Android rejected the launcher query. $details")
            }
            return output.toString(Charsets.UTF_8.name()).trim()
        } catch (error: InterruptedException) {
            process.destroyForcibly()
            Thread.currentThread().interrupt()
            throw IOException("The launcher inventory query was interrupted.", error)
        } catch (error: IOException) {
            process.destroyForcibly()
            Log.e(TAG, "Launcher inventory command failed", error)
            throw error
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    companion object {
        private const val TAG = "PrivilegedInventory"
        private const val MAX_RESPONSE_BYTES = 16_384
        private const val COMMAND_TIMEOUT_SECONDS = 20L
    }
}
