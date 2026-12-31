package space.linuxct.nothing.icongen

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import android.os.RemoteException
import rikka.shizuku.Shizuku
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

internal class ShizukuLauncherQuery(context: Context) : PrivilegedLauncherQuery {
    private val appContext = context.applicationContext
    private val args = Shizuku.UserServiceArgs(
        ComponentName(appContext.packageName, PrivilegedInventoryUserService::class.java.name),
    ).daemon(false)
        .processNameSuffix("inventory")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)
    private val connected = CountDownLatch(1)
    private val service = AtomicReference<IPrivilegedInventoryService?>()
    private var bound = false
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service.set(IPrivilegedInventoryService.Stub.asInterface(binder))
            connected.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service.set(null)
            connected.countDown()
        }

        override fun onBindingDied(name: ComponentName) {
            service.set(null)
            connected.countDown()
        }

        override fun onNullBinding(name: ComponentName) {
            service.set(null)
            connected.countDown()
        }
    }

    override fun launcherComponents(userId: Int): List<ComponentName> =
        LauncherInventoryShellProtocol.parseComponents(query { it.queryLauncherComponents(userId) })

    override fun packageApkPaths(userId: Int, packageNames: Collection<String>): Map<String, List<File>> {
        val result = linkedMapOf<String, List<File>>()
        for (batch in packageNames.distinct().chunked(8)) {
            val response = query { it.queryPackageApkPaths(userId, batch.toTypedArray()) }
            result.putAll(LauncherInventoryShellProtocol.parsePackagePaths(response))
        }
        return result
    }

    override fun close() {
        if (bound) {
            bound = false
            service.set(null)
            Shizuku.unbindUserService(args, connection, true)
        }
    }

    private fun query(operation: (IPrivilegedInventoryService) -> String): String {
        if (!Shizuku.pingBinder()) {
            throw IOException("Start Shizuku, then try the full app scan again.")
        }
        if (Shizuku.checkSelfPermission() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("Allow IconGen in Shizuku before scanning all apps.")
        }
        if (Shizuku.getVersion() < 10) {
            throw IOException("Update Shizuku to a recent version before scanning all apps.")
        }
        try {
            if (!bound) {
                Shizuku.bindUserService(args, connection)
                bound = true
            }
            if (!connected.await(SERVICE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw IOException("Shizuku did not start IconGen’s inventory service in time.")
            }
            val remote = service.get()
                ?: throw IOException("Shizuku’s inventory service disconnected.")
            if (!remote.asBinder().pingBinder()) throw IOException("Shizuku’s inventory service disconnected.")
            return operation(remote)
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("The Shizuku app scan was interrupted.", error)
        } catch (error: RemoteException) {
            throw IOException("Shizuku could not query the launcher inventory.", error)
        }
    }

    private companion object {
        private const val SERVICE_TIMEOUT_SECONDS = 20L
    }
}
