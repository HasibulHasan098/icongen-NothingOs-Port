package space.linuxct.nothing.icongen

import android.content.pm.PackageManager
import android.os.Build
import rikka.shizuku.Shizuku

internal object ShizukuInventoryAccess {
    private const val REQUEST_CODE = 7214
    private var permissionListener: Shizuku.OnRequestPermissionResultListener? = null

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= 24

    fun isRunning(): Boolean = isSupported() && Shizuku.pingBinder()

    fun hasPermission(): Boolean =
        isRunning() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED

    fun requestPermission() {
        check(isRunning()) { "Start Shizuku before requesting app-list access." }
        Shizuku.requestPermission(REQUEST_CODE)
    }

    fun listenForPermissionResult(onResult: (Boolean) -> Unit) {
        stopListening()
        permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == REQUEST_CODE) onResult(grantResult == PackageManager.PERMISSION_GRANTED)
        }.also(Shizuku::addRequestPermissionResultListener)
    }

    fun stopListening() {
        permissionListener?.let(Shizuku::removeRequestPermissionResultListener)
        permissionListener = null
    }
}
