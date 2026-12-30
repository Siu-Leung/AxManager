package frb.axeron.server.util

import android.content.pm.PackageInfo
import android.os.Build
import android.os.IBinder
import android.os.ServiceManager
import android.util.Log
import java.lang.reflect.InvocationTargetException
import rikka.hidden.compat.PackageManagerApis

/** Reads installed packages without changing the caller, flags, or user being queried. */
internal object PackageManagerCompat {
    private const val SDK_WITH_PACKAGE_INFO_LIST = 37
    private const val PACKAGE_SERVICE = "package"
    private const val PACKAGE_MANAGER_INTERFACE = "android.content.pm.IPackageManager"
    private const val LOG_TAG = "AxPackageManagerCompat"

    /**
     * Returns installed packages visible to the current caller for [userId] and [flags].
     * Returns an empty list if the package service cannot answer; it never widens visibility.
     */
    fun getInstalledPackages(flags: Long, userId: Int): List<PackageInfo?> {
        if (Build.VERSION.SDK_INT < SDK_WITH_PACKAGE_INFO_LIST) {
            return PackageManagerApis.getInstalledPackagesNoThrow(flags, userId)
        }
        return try {
            queryPackages(flags, userId)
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

    private fun queryPackages(flags: Long, userId: Int): List<PackageInfo> {
        val binder = ServiceManager.getService(PACKAGE_SERVICE) ?: return emptyList()
        val stub = Class.forName("$PACKAGE_MANAGER_INTERFACE\$Stub")
        val packageManager = stub.getMethod("asInterface", IBinder::class.java)
            .invoke(null, binder) ?: return emptyList()
        // Resolve by parameter types: SDK 37 changed the return descriptor, not the inputs.
        val query = Class.forName(PACKAGE_MANAGER_INTERFACE).getMethod(
            "getInstalledPackages", Long::class.javaPrimitiveType, Int::class.javaPrimitiveType,
        )
        val slice = query.invoke(packageManager, flags, userId) ?: return emptyList()
        val entries = slice.javaClass.getMethod("getList").invoke(slice)
        return (entries as? List<*>)?.filterIsInstance<PackageInfo>() ?: emptyList()
    }

    private fun logFailure(failure: Throwable): List<PackageInfo> {
        Log.w(LOG_TAG, "Installed package query failed: ${failure.javaClass.simpleName}")
        return emptyList()
    }
}
