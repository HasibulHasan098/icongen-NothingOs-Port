package space.linuxct.nothing.icongen

import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.BitmapDrawable
import android.os.UserHandle
import android.os.Build
import android.util.AtomicFile
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

internal data class PrivilegedAppIcon(
    val componentName: String,
    val label: String,
    val sourcePackage: String,
    val sourceIdentity: String,
    val userId: Int,
    val profileSerial: Long,
    val icon: Drawable,
)

internal object LauncherInventoryShellProtocol {
    private val packageNamePattern = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")

    fun componentCommand(userId: Int): String {
        require(userId >= 0) { "Android user id must not be negative." }
        return "/system/bin/cmd package query-activities --components --user $userId " +
            "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER"
    }

    fun packagePathCommands(userId: Int, packageNames: Collection<String>): List<String> {
        require(userId >= 0) { "Android user id must not be negative." }
        return packageNames.distinct().chunked(8).map { batch ->
            buildString {
                append("set -f; ")
                for (packageName in batch) {
                    require(packageNamePattern.matches(packageName)) {
                        "Android returned an invalid package name."
                    }
                    append("echo PACKAGE=").append(packageName).append("; ")
                    append("/system/bin/pm path --user ").append(userId).append(" '")
                        .append(packageName).append("'; ")
                }
            }
        }
    }

    fun parseComponents(output: String): List<ComponentName> =
        output.split(Regex("\\s+")).mapNotNull { value ->
            val component = ComponentName.unflattenFromString(value) ?: return@mapNotNull null
            component.takeIf { packageNamePattern.matches(it.packageName) }
        }.distinct()

    fun parsePackagePaths(output: String): Map<String, List<File>> {
        val result = linkedMapOf<String, MutableList<File>>()
        var currentPackage: String? = null
        for (line in output.lineSequence().map(String::trim).filter(String::isNotEmpty)) {
            if (line.startsWith("PACKAGE=")) {
                val packageName = line.removePrefix("PACKAGE=")
                require(packageNamePattern.matches(packageName)) {
                    "Android returned an invalid package name."
                }
                currentPackage = packageName
                result.getOrPut(packageName) { ArrayList() }
            } else if (line.startsWith("package:")) {
                val packageName = currentPackage
                    ?: throw IOException("Android returned an APK path without a package name.")
                val path = line.removePrefix("package:")
                if (!path.startsWith("/") || !path.endsWith(".apk")) {
                    throw IOException("Android returned an invalid APK path.")
                }
                result.getValue(packageName).add(File(path))
            } else {
                throw IOException("Android returned an unexpected launcher inventory response.")
            }
        }
        return result
    }
}

internal object ArchivedLauncherIcons {
    private const val SOURCE_IDENTITY_PREFIX = "privileged-archive-v1:"

    @Suppress("DEPRECATION")
    fun load(
        context: Context,
        components: Collection<ComponentName>,
        packagePaths: Map<String, List<File>>,
        userId: Int,
        profileSerial: Long,
    ): List<PrivilegedAppIcon> {
        val byPackage = components.groupBy(ComponentName::getPackageName)
        val result = ArrayList<PrivilegedAppIcon>()
        for ((packageName, packageComponents) in byPackage) {
            val paths = packagePaths[packageName]
                ?: throw IOException("Android did not return an APK path for $packageName.")
            val baseApk = paths.firstOrNull { it.name == "base.apk" } ?: paths.firstOrNull()
                ?: throw IOException("Android returned no APK files for $packageName.")
            if (paths.any { !it.isFile || !it.canRead() }) {
                throw IOException("IconGen cannot read the APK resources for $packageName.")
            }
            val packageInfo = context.packageManager.getPackageArchiveInfo(
                baseApk.absolutePath, PackageManager.GET_ACTIVITIES,
            ) ?: throw IOException("IconGen could not read the APK metadata for $packageName.")
            val appInfo = packageInfo.applicationInfo
                ?: throw IOException("The APK metadata for $packageName has no application information.")
            appInfo.sourceDir = baseApk.absolutePath
            appInfo.publicSourceDir = baseApk.absolutePath
            val splitPaths = paths.filterNot { it == baseApk }.map(File::getAbsolutePath).toTypedArray()
            appInfo.splitSourceDirs = splitPaths.takeIf { it.isNotEmpty() }
            appInfo.splitPublicSourceDirs = splitPaths.takeIf { it.isNotEmpty() }
            val activities = packageInfo.activities.orEmpty()
            val sourceIdentity = packageIdentity(packageInfo, paths)
            for (component in packageComponents) {
                val activity = activities.firstOrNull { it.name == component.className }
                    ?: throw IOException("The APK metadata for ${component.flattenToString()} is unavailable.")
                activity.applicationInfo = appInfo
                val label = activity.loadLabel(context.packageManager)?.toString()
                    ?.takeIf(String::isNotBlank)
                    ?: appInfo.loadLabel(context.packageManager)?.toString()
                    ?.takeIf(String::isNotBlank)
                    ?: component.className.substringAfterLast('.')
                val icon = try {
                    activity.loadIcon(context.packageManager)
                } catch (error: RuntimeException) {
                    Log.e("PrivilegedInventory", "Could not load icon for ${component.flattenToString()}", error)
                    throw IOException("IconGen could not load the app icon for $label.", error)
                }
                result.add(PrivilegedAppIcon(
                    component.flattenToString(), label, packageName, sourceIdentity,
                    userId, profileSerial, icon,
                ))
            }
        }
        return result
    }

    private fun packageIdentity(info: PackageInfo, paths: List<File>): String =
        sourceIdentity(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong(), paths)

    internal fun sourceIdentity(versionCode: Long, paths: List<File>): String {
        val files = JSONArray()
        for (file in paths.sortedBy(File::getAbsolutePath)) {
            files.put(JSONObject()
                .put("path", file.absolutePath)
                .put("lastModified", file.lastModified())
                .put("length", file.length()))
        }
        return SOURCE_IDENTITY_PREFIX + JSONObject()
            .put("versionCode", versionCode)
            .put("files", files)
            .toString()
    }

    internal fun isArchiveIdentity(identity: String): Boolean =
        identity.startsWith(SOURCE_IDENTITY_PREFIX)

    internal fun sourceFilesAreCurrent(identity: String): Boolean {
        if (!isArchiveIdentity(identity)) return false
        val root = try {
            JSONObject(identity.removePrefix(SOURCE_IDENTITY_PREFIX))
        } catch (_: org.json.JSONException) {
            return false
        }
        if (!root.has("versionCode")) return false
        val files = root.optJSONArray("files") ?: return false
        if (files.length() == 0) return false
        for (index in 0 until files.length()) {
            val item = files.optJSONObject(index) ?: return false
            val path = item.optString("path")
            if (path.isBlank()) return false
            val file = File(path)
            if (!file.isFile || !file.canRead() ||
                file.lastModified() != item.optLong("lastModified", -1) ||
                file.length() != item.optLong("length", -1)
            ) return false
        }
        return true
    }

    internal fun sourceIsCurrent(context: Context, identity: String): Boolean {
        if (!sourceFilesAreCurrent(identity)) return false
        val root = JSONObject(identity.removePrefix(SOURCE_IDENTITY_PREFIX))
        val files = root.getJSONArray("files")
        val paths = (0 until files.length()).map { File(files.getJSONObject(it).getString("path")) }
        val baseApk = paths.firstOrNull { it.name == "base.apk" } ?: paths.first()
        val packageInfo = context.packageManager.getPackageArchiveInfo(baseApk.absolutePath, 0) ?: return false
        val currentVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            packageInfo.versionCode.toLong()
        }
        return currentVersionCode == root.getLong("versionCode")
    }
}

internal object PrivilegedAppIconCache {
    private const val INDEX_NAME = "inventory.json"
    private const val ICON_DIRECTORY = "icons"
    private const val TAG = "PrivilegedInventory"

    data class CachedApp(
        val componentName: String,
        val label: String,
        val sourcePackage: String,
        val sourceIdentity: String,
        val userId: Int,
        val profileSerial: Long,
        val iconFile: File,
    )

    fun replace(context: Context, entries: Collection<PrivilegedAppIcon>) {
        val folder = File(context.filesDir, "privileged_app_inventory/$ICON_DIRECTORY")
        if (!folder.isDirectory && !folder.mkdirs()) {
            throw IOException("IconGen could not create its app icon cache.")
        }
        val oldEntries = readEntries(context)
        val unique = entries.associateBy(PrivilegedAppIcon::componentName).values
        val stored = unique.map { entry ->
            val fileName = "${AaptResourceCache.digest(entry.componentName.toByteArray())}.png"
            val iconFile = File(folder, fileName)
            writeIcon(iconFile, entry.icon)
            CachedApp(
                entry.componentName, entry.label, entry.sourcePackage, entry.sourceIdentity,
                entry.userId, entry.profileSerial, iconFile,
            )
        }
        writeIndex(context, stored)
        val keep = stored.mapTo(HashSet()) { it.iconFile.absolutePath }
        oldEntries.map(CachedApp::iconFile).filterNot { it.absolutePath in keep }.forEach { old ->
            if (old.exists() && !old.delete()) {
                Log.w(TAG, "Could not remove stale cached icon ${old.name}")
            }
        }
    }

    fun loadApps(context: Context, profiles: Map<Int, UserHandle>, density: Int): List<AppScanner.AppIcon> =
        readEntries(context).mapNotNull { entry ->
            val user = profiles[entry.userId]
                ?: throw IOException("The profile for ${entry.label} is no longer available.")
            val bitmap = android.graphics.BitmapFactory.decodeFile(entry.iconFile.absolutePath)
                ?: throw IOException("The cached icon for ${entry.label} is unreadable. Scan apps again.")
            val drawable = BitmapDrawable(context.resources, bitmap)
            AppScanner.AppIcon(
                entry.componentName, entry.label, user, entry.profileSerial, entry.sourcePackage,
                entry.sourceIdentity, context.applicationContext, null, null, density, drawable,
            )
        }

    fun identities(context: Context): Map<String, String> =
        readEntries(context).associate { "${it.profileSerial}:${it.sourcePackage}" to it.sourceIdentity }

    private fun readEntries(context: Context): List<CachedApp> {
        val index = indexFile(context)
        if (!index.isFile) return emptyList()
        val root = try {
            JSONObject(AtomicFile(index).openRead().bufferedReader().use { it.readText() })
        } catch (error: Exception) {
            Log.e(TAG, "Could not read the saved app inventory", error)
            throw IOException("The saved app inventory is damaged. Scan apps again.", error)
        }
        if (root.optInt("version") != 1) throw IOException("The saved app inventory version is unsupported.")
        val entries = root.optJSONArray("apps")
            ?: throw IOException("The saved app inventory has no app list.")
        return (0 until entries.length()).map { position ->
            val item = entries.getJSONObject(position)
            val iconFile = File(File(index.parentFile, ICON_DIRECTORY), item.getString("icon"))
            if (!iconFile.isFile) throw IOException("A cached app icon is missing. Scan apps again.")
            CachedApp(
                item.getString("component"), item.getString("label"), item.getString("package"),
                item.getString("identity"), item.getInt("userId"), item.getLong("profileSerial"),
                iconFile,
            )
        }
    }

    private fun writeIndex(context: Context, entries: Collection<CachedApp>) {
        val apps = JSONArray()
        for (entry in entries) {
            apps.put(JSONObject()
                .put("component", entry.componentName)
                .put("label", entry.label)
                .put("package", entry.sourcePackage)
                .put("identity", entry.sourceIdentity)
                .put("userId", entry.userId)
                .put("profileSerial", entry.profileSerial)
                .put("icon", entry.iconFile.name))
        }
        val bytes = JSONObject().put("version", 1).put("apps", apps)
            .toString().toByteArray(Charsets.UTF_8)
        val atomic = AtomicFile(indexFile(context))
        val stream = atomic.startWrite()
        try {
            stream.write(bytes)
            atomic.finishWrite(stream)
        } catch (error: Throwable) {
            atomic.failWrite(stream)
            throw error
        }
    }

    private fun writeIcon(file: File, drawable: Drawable) {
        val width = drawable.intrinsicWidth.takeIf { it > 0 }?.coerceAtMost(512) ?: 192
        val height = drawable.intrinsicHeight.takeIf { it > 0 }?.coerceAtMost(512) ?: 192
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, width, height)
            drawable.draw(canvas)
            val atomic = AtomicFile(file)
            val stream = atomic.startWrite()
            try {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                    throw IOException("IconGen could not encode an app icon.")
                }
                atomic.finishWrite(stream)
            } catch (error: Throwable) {
                atomic.failWrite(stream)
                throw error
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun indexFile(context: Context) = File(
        File(context.filesDir, "privileged_app_inventory"), INDEX_NAME,
    )
}
