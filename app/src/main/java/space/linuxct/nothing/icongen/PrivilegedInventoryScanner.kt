package space.linuxct.nothing.icongen

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.os.UserManager
import java.io.File
import java.io.IOException

internal interface PrivilegedLauncherQuery : AutoCloseable {
    fun launcherComponents(userId: Int): List<ComponentName>
    fun packageApkPaths(userId: Int, packageNames: Collection<String>): Map<String, List<File>>
    override fun close() = Unit
}

internal class WirelessAdbLauncherQuery(context: Context) : PrivilegedLauncherQuery {
    private val endpoint = WirelessAdbAccess.lastEndpoint(context)
        ?: throw IOException("Pair IconGen with Wireless ADB before scanning all apps.")
    private val client = WirelessAdbClient(context.applicationContext)

    init {
        if (!WirelessAdbAccess.hasIdentity(context)) {
            throw IOException("Pair IconGen with Wireless ADB before scanning all apps.")
        }
        try {
            AppSelfUpdater.requireWirelessDebuggingNotDisabled(context)
        } catch (error: IllegalStateException) {
            throw IOException(error.message ?: "Turn on Wireless debugging before scanning all apps.", error)
        }
    }

    override fun launcherComponents(userId: Int): List<ComponentName> =
        client.launcherComponents(endpoint, userId)

    override fun packageApkPaths(userId: Int, packageNames: Collection<String>): Map<String, List<File>> =
        client.packageApkPaths(endpoint, userId, packageNames)
}

internal object PrivilegedInventoryScanner {
    @Synchronized
    fun refresh(context: Context, query: PrivilegedLauncherQuery): Int {
        try {
            val launcherApps = context.getSystemService(LauncherApps::class.java)
            val users = context.getSystemService(UserManager::class.java)
            val visible = AppScanner.inventory(context, includeCached = false).apps
                .mapTo(HashSet()) { it.componentName }
            val entries = ArrayList<PrivilegedAppIcon>()
            for (user in launcherApps.profiles) {
                val serial = users.getSerialNumberForUser(user)
                if (serial < 0) continue
                val userId = user.hashCode()
                val discovered = query.launcherComponents(userId)
                    .filterNot { it.packageName == context.packageName || it.packageName == IconPackAssembler.PACKAGE_NAME }
                val missing = discovered.filterNot { it.flattenToString() in visible }
                if (missing.isEmpty()) continue
                val packages = missing.mapTo(LinkedHashSet()) { it.packageName }
                val apkPaths = query.packageApkPaths(userId, packages)
                for (batch in packages.chunked(8)) {
                    if (batch.any { apkPaths[it].isNullOrEmpty() }) {
                        throw IOException("Android could not provide APK paths for every discovered app.")
                    }
                }
                entries += ArchivedLauncherIcons.load(context, missing, apkPaths, userId, serial)
            }
            PrivilegedAppIconCache.replace(context, entries)
            return entries.size
        } finally {
            query.close()
        }
    }
}
