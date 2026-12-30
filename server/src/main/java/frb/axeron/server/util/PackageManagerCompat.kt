package frb.axeron.server.util

import android.content.pm.PackageInfo
import android.os.Build
import android.os.IBinder
import android.os.ServiceManager
import android.util.Log
import rikka.hidden.compat.PackageManagerApis
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * Android 17 (SDK 37) changed `IPackageManager.getInstalledPackages(long, int)` to return
 * `android.content.pm.PackageInfoList` instead of `ParceledListSlice`. `rikka.hidden:compat:4.4.0`
 * calls the interface method with the old return type, gets a `NoSuchMethodError`, and its
 * `getInstalledPackagesNoThrow` swallows that and returns an empty list. The server then can never
 * find the manager APK and loops on "can't tell the manager yet".
 *
 * Below SDK 37 this helper keeps the original `PackageManagerApis` path. On SDK 37+ it reads the
 * list through the same hidden API without a compile-time return-type cast: call
 * `getInstalledPackages(long, int)` reflectively on `IPackageManager`, then `getList()` on
 * whatever object comes back (both `ParceledListSlice` and `PackageInfoList` have it).
 */
object PackageManagerCompat {
    private const val SDK_WITH_PACKAGE_INFO_LIST = 37
    private const val PACKAGE_SERVICE = "package"
    private const val PACKAGE_MANAGER_INTERFACE = "android.content.pm.IPackageManager"
    private const val LOG_TAG = "AxPackageManagerCompat"
    private val EMPTY: List<PackageInfo> = emptyList()

    private class CachedPm(
        val binder: IBinder,
        val proxy: Any,
        val queryMethod: Method
    )

    @Volatile
    private var cached: CachedPm? = null

    private fun packageManager(): CachedPm? {
        cached?.takeIf { it.binder.isBinderAlive }?.let { return it }
        return try {
            val binder = ServiceManager.getService(PACKAGE_SERVICE) ?: return null
            val iface = Class.forName(PACKAGE_MANAGER_INTERFACE)
            val stub = Class.forName("$PACKAGE_MANAGER_INTERFACE\$Stub")
            val proxy = stub.getMethod("asInterface", IBinder::class.java)
                .invoke(null, binder) ?: return null
            // Resolve by parameter types on the interface: SDK 37 changed the return descriptor, not the inputs.
            val queryMethod = iface.getMethod(
                "getInstalledPackages", Long::class.javaPrimitiveType, Int::class.javaPrimitiveType
            )
            CachedPm(binder, proxy, queryMethod).also { cached = it }
        } catch (failure: InvocationTargetException) {
            logFailure(failure.targetException ?: failure)
            null
        } catch (failure: ReflectiveOperationException) {
            logFailure(failure)
            null
        } catch (failure: SecurityException) {
            logFailure(failure)
            null
        } catch (failure: LinkageError) {
            logFailure(failure)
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
        if (Build.VERSION.SDK_INT < SDK_WITH_PACKAGE_INFO_LIST) {
            return PackageManagerApis.getInstalledPackagesNoThrow(flags, userId).filterNotNull()
        }
        val pm = packageManager() ?: return EMPTY
        return try {
            val result = pm.queryMethod.invoke(pm.proxy, flags, userId) ?: return EMPTY
            val list = try {
                result.javaClass.getMethod("getList").invoke(result) as? List<*>
            } catch (_: NoSuchMethodException) {
                result as? List<*>
            }
            list?.filterIsInstance<PackageInfo>() ?: EMPTY
        } catch (failure: InvocationTargetException) {
            logFailure(failure.targetException ?: failure)
        } catch (failure: ReflectiveOperationException) {
            logFailure(failure)
        } catch (failure: SecurityException) {
            logFailure(failure)
        } catch (failure: LinkageError) {
            logFailure(failure)
        }
    }

    private fun logFailure(failure: Throwable): List<PackageInfo> {
        Log.w(LOG_TAG, "Installed package query failed: ${failure.javaClass.simpleName}")
        return EMPTY
    }
}
