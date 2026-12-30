package frb.axeron.manager.ui.viewmodel

import android.content.Context
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.os.Parcelable
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import frb.axeron.manager.ui.webui.AppIconUtil
import frb.axeron.manager.ui.webui.AxWebLoader
import kotlinx.parcelize.Parcelize
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** Shared app model and WebUI icon handler (legacy AppsScreen and duplicate startup scan removed). */
object AppsViewModel {
    @Parcelize
    data class AppInfo(
        val label: String,
        val pinyinLabel: String,
        val packageInfo: PackageInfo,
        val isAdded: Boolean,
        /** Privilege list only: denied in the manager, so its requests get no dialog. */
        val isDenied: Boolean = false,
    ) : Parcelable {
        class Handler : AxWebLoader.PathHandler {
            override fun handle(
                context: Context,
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                val packageName = request.url.path?.removePrefix("/").orEmpty()
                if (packageName.isEmpty()) return null
                val icon: Bitmap? = AppIconUtil.loadAppIconSync(packageName, 512)
                if (icon != null) {
                    val stream = ByteArrayOutputStream()
                    icon.compress(Bitmap.CompressFormat.PNG, 100, stream)
                    val inputStream = ByteArrayInputStream(stream.toByteArray())
                    return WebResourceResponse("image/png", null, inputStream).apply {
                        responseHeaders = mapOf("Access-Control-Allow-Origin" to "*")
                    }
                }
                return null
            }
        }

        val packageName: String
            get() = packageInfo.packageName
        val uid: Int
            get() = packageInfo.applicationInfo?.uid ?: -1
    }
}
