package frb.axeron.server.util

import android.content.pm.PackageInfo
import android.os.ServiceManager
import java.lang.reflect.Method

/**
 * Android 17 (SDK 37) changed `IPackageManager.getInstalledPackages(long, int)` to return
 * `android.content.pm.PackageInfoList` instead of `ParceledListSlice`. `rikka.hidden:compat:4.4.0`
 * calls the interface method with the old return type, gets a `NoSuchMethodError`, and its
 * `getInstalledPackagesNoThrow` swallows that and returns an empty list. The server then can never
 * find the manager APK and loops on "can't tell the manager yet".
 *
 * This helper reads the list through the same hidden API but without a compile-time return-type
 * cast: call `getInstalledPackages(long, int)` reflectively, then `getList()` on whatever object
 * comes back (both `ParceledListSlice` and `PackageInfoList` have it).
 */
object PackageManagerCompat {
    private val EMPTY: List<PackageInfo> = emptyList()

    @Volatile
    private var cached: Any? = null

    private fun packageManager(): Any? {
        cached?.let { return it }
        return try {
            val binder = ServiceManager.getService("package") ?: return null
            val stub = Class.forName("android.content.pm.IPackageManager\$Stub")
            val pm = stub.getMethod("asInterface", Class.forName("android.os.IBinder"))
                .invoke(null, binder)
            cached = pm
            pm
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Same contract as `PackageManagerApis.getInstalledPackagesNoThrow(flags, userId)`, but
     * tolerant of the Android 17 return-type change. Never throws; returns an empty list on any
     * failure, like the rikka helper did.
     */
    @JvmStatic
    fun getInstalledPackages(flags: Long, userId: Int): List<PackageInfo> {
        val pm = packageManager() ?: return EMPTY
        try {
            val method: Method = pm.javaClass.getMethod(
                "getInstalledPackages", Long::class.javaPrimitiveType, Int::class.javaPrimitiveType
            )
            val result = method.invoke(pm, flags, userId) ?: return EMPTY
            val list = try {
                result.javaClass.getMethod("getList").invoke(result) as? List<*>
            } catch (_: Throwable) {
                result as? List<*>
            }
            return list?.filterIsInstance<PackageInfo>() ?: EMPTY
        } catch (_: Throwable) {
            return EMPTY
        }
    }
}
