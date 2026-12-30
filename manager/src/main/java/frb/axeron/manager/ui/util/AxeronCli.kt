package frb.axeron.manager.ui.util

import android.util.Log
import com.topjohnwu.superuser.Shell
import frb.axeron.manager.AxeronApplication.Companion.axeronApp
import java.io.File

private const val TAG = "AxeronCli"

/** The manager's own axsh client; it reaches the server through the in-process AxBroker. */
private val axshPath: String
    get() = File(axeronApp.applicationInfo.nativeLibraryDir, "libaxsh.so").absolutePath

fun createShellBuilder(globalMnt: Boolean = false): Shell.Builder {
    return Shell.Builder.create().run {
        val cmd = buildString {
            append("'$axshPath'")
            append(" || ")
            append("su")
            if (globalMnt) append(" --mount-master")
        }
        setCommands("sh", "-c", cmd)
    }
}

fun createShell(globalMnt: Boolean = false): Shell {
    return runCatching {
        createShellBuilder(globalMnt).build()
    }.getOrElse { e ->
        Log.w(TAG, "su failed: ", e)
        Shell.Builder.create().apply {
            if (globalMnt) setFlags(Shell.FLAG_MOUNT_MASTER)
        }.build()
    }
}

private val FALLBACK_SU_PATHS = listOf(
    "/data/adb/ksu/bin/su",
    "/data/adb/ap/bin/su",
    "/sbin/su",
    "/system/xbin/su",
    "/system/bin/su",
)

/**
 * Acquires a dedicated root (`su`) shell directly, bypassing `libaxsh.so`.
 * Avoids the 3 s `AxBroker` wait when the server is offline, avoids attaching to an
 * already-running ADB-mode (`uid=2000`) server, and tries explicit `su` paths (e.g. when
 * KernelSU SuCompat is disabled) without throwing `NoShellException`.
 */
fun createRootShell(globalMnt: Boolean = false): Shell? {
    val primary = runCatching {
        Shell.Builder.create().apply {
            if (globalMnt) setFlags(Shell.FLAG_MOUNT_MASTER)
        }.build()
    }.getOrNull()
    if (primary != null) {
        if (primary.isRoot) return primary
        runCatching { primary.close() }
    }

    for (suPath in FALLBACK_SU_PATHS) {
        val cmd = if (globalMnt) arrayOf(suPath, "--mount-master") else arrayOf(suPath)
        val fallback = runCatching {
            Shell.Builder.create().setCommands(*cmd).build()
        }.getOrNull()
        if (fallback != null) {
            if (fallback.isRoot) return fallback
            runCatching { fallback.close() }
        }
    }
    return null
}

inline fun <T> withNewShell(
    globalMnt: Boolean = false,
    block: Shell.() -> T
): T {
    return createShell(globalMnt).use(block)
}
