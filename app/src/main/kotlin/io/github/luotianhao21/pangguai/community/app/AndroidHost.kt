package io.github.luotianhao21.pangguai.community.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.app.captcha.AliyunCaptchaOverlay
import io.github.luotianhao21.pangguai.community.app.captcha.CaptchaOutcome
import java.io.File
import java.lang.ref.WeakReference

/**
 * The only place that may touch a live [Activity].
 *
 * `MainActivity` attaches/detaches itself; the ViewModel and the Alipay bridge ask this host to
 * run the few operations that need an Activity (opening a URL, the Alipay SDK entry points, the
 * package installer). The ViewModel never stores an Activity, so a configuration change cannot
 * leak one.
 */
class AndroidHost {

    private var activityRef: WeakReference<Activity>? = null
    private var captchaOverlay: AliyunCaptchaOverlay? = null

    fun attach(activity: Activity) {
        if (activityRef?.get() !== activity) {
            // A new Activity means the old overlay belongs to a dead window.
            captchaOverlay?.dismiss()
            captchaOverlay = null
        }
        activityRef = WeakReference(activity)
    }

    fun detach(activity: Activity) {
        if (activityRef?.get() === activity) {
            captchaOverlay?.dismiss()
            captchaOverlay = null
            activityRef = null
        }
    }

    fun activity(): Activity? = activityRef?.get()?.takeUnless { it.isFinishing || it.isDestroyed }

    /**
     * Shows the Ali Cloud captcha overlay above the current screen.
     *
     * [onResult] receives the captcha parameter exactly once, or `null` when the user cancelled,
     * the SDK failed, or the 12 s initialisation window elapsed. The parameter is never logged.
     */
    fun startLoginCaptcha(onResult: (CaptchaOutcome) -> Unit): Boolean {
        val activity = activity()
        if (activity == null) {
            onResult(CaptchaOutcome.Failed("无法启动安全验证，请稍后重试"))
            return false
        }
        val overlay = captchaOverlay ?: AliyunCaptchaOverlay(activity).also { captchaOverlay = it }
        return overlay.show(onResult)
    }

    /** Dismisses the overlay if present; returns whether one was showing. */
    fun cancelLoginCaptcha(): Boolean {
        val overlay = captchaOverlay ?: return false
        val showing = overlay.isShowing
        overlay.dismiss()
        return showing
    }

    fun isLoginCaptchaShowing(): Boolean = captchaOverlay?.isShowing == true

    /** Opens an http(s) URL outside the app (Custom Tabs would be better on a real device). */
    fun openUrl(url: String): Boolean {
        val activity = activity() ?: return false
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            activity.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /** Whether this build may ask the user to allow installing unknown apps. */
    fun canRequestInstallPackages(): Boolean {
        val activity = activity() ?: return false
        return activity.packageManager.canRequestPackageInstalls()
    }

    /** Sends the user to the system "install unknown apps" screen for this package. */
    fun requestInstallPermission(): Boolean {
        val activity = activity() ?: return false
        if (activity.packageManager.canRequestPackageInstalls()) return true
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
            .setData(Uri.parse("package:${activity.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            activity.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /** Hands a verified APK to the system installer; the user still has to confirm. */
    fun installApk(apk: File): Outcome<Unit> {
        val activity = activity() ?: return Outcome.failure(
            io.github.luotianhao21.pangguai.community.core.util.AppError.InvalidInput(
                "没有可用的界面上下文，无法拉起安装器",
            ),
        )
        if (!canRequestInstallPackages()) {
            requestInstallPermission()
            return Outcome.failure(
                io.github.luotianhao21.pangguai.community.core.util.AppError.InvalidInput(
                    "请先在系统设置中允许本应用安装未知来源应用",
                ),
            )
        }
        val authority = "${activity.packageName}.fileprovider"
        val uri: Uri = androidx.core.content.FileProvider.getUriForFile(activity, authority, apk)
        val intent = Intent(Intent.ACTION_VIEW)
        intent.setDataAndType(uri, "application/vnd.android.package-archive")
        // Some installers only read the ClipData, some only the data URI: provide both.
        intent.clipData = android.content.ClipData.newRawUri("update", uri)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return runCatching {
            activity.startActivity(intent)
            Outcome.success(Unit)
        }.getOrElse { error ->
            Outcome.failure(
                io.github.luotianhao21.pangguai.community.core.util.AppError.Unknown(
                    "无法拉起系统安装器：${error.message ?: error.javaClass.simpleName}",
                    error,
                ),
            )
        }
    }
}
