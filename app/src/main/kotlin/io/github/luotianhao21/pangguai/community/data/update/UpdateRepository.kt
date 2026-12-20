package io.github.luotianhao21.pangguai.community.data.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import io.github.luotianhao21.pangguai.community.core.log.PgLogger
import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.data.remote.api.CommunityApi
import io.github.luotianhao21.pangguai.community.data.remote.dto.ReleaseDto
import io.github.luotianhao21.pangguai.community.data.remote.dto.UpdateResponseDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/** A release advertised by `GET /api/v1/app/update`. */
data class UpdateRelease(
    val versionCode: Long,
    val versionName: String,
    val sha256: String,
    val sizeBytes: Long,
    val downloadUrl: String,
    val notes: String? = null,
)

data class UpdateStatus(
    val updateAvailable: Boolean,
    val currentVersionCode: Long,
    val release: UpdateRelease?,
)

/**
 * Release verification rules, kept free of Android types so they can be unit tested.
 */
object UpdateVerifier {

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Size + digest of the downloaded artifact must match the manifest. */
    fun verifyArtifact(
        actualSize: Long,
        actualSha256: String,
        expectedSize: Long,
        expectedSha256: String,
    ): Outcome<Unit> = when {
        expectedSize <= 0L -> Outcome.failure(AppError.InvalidInput("发布清单缺少安装包体积"))
        expectedSha256.isBlank() -> Outcome.failure(AppError.InvalidInput("发布清单缺少 SHA-256"))
        actualSize != expectedSize ->
            Outcome.failure(AppError.InvalidInput("安装包体积不符：期望 $expectedSize，实际 $actualSize"))
        !actualSha256.equals(expectedSha256.trim(), ignoreCase = true) ->
            Outcome.failure(AppError.InvalidInput("安装包 SHA-256 校验失败"))
        else -> Outcome.success(Unit)
    }

    /**
     * The downloaded APK must be the same app, a newer (or equal) version code, and signed with
     * the certificate the installed package already trusts.
     */
    fun verifyPackageIdentity(
        installedPackageName: String,
        installedVersionCode: Long,
        installedSignerSha256: Set<String>,
        archivePackageName: String?,
        archiveVersionCode: Long,
        archiveSignerSha256: Set<String>,
    ): Outcome<Unit> = when {
        archivePackageName.isNullOrBlank() ->
            Outcome.failure(AppError.InvalidInput("无法读取安装包包名"))
        archivePackageName != installedPackageName ->
            Outcome.failure(AppError.InvalidInput("包名不一致：$archivePackageName"))
        archiveVersionCode < installedVersionCode ->
            Outcome.failure(AppError.InvalidInput("安装包版本低于当前版本"))
        installedSignerSha256.isEmpty() ->
            Outcome.failure(AppError.InvalidInput("无法读取当前应用签名"))
        archiveSignerSha256.isEmpty() || archiveSignerSha256.intersect(installedSignerSha256).isEmpty() ->
            Outcome.failure(AppError.InvalidInput("安装包签名与当前应用不一致，已拒绝安装"))
        else -> Outcome.success(Unit)
    }
}

/**
 * Update flow: check → download to app cache → verify (size, SHA-256, package, version, signer)
 * → hand the file to the system installer. Nothing is installed silently; a failed step keeps the
 * old version and deletes the partial download.
 */
class UpdateRepository(
    private val context: Context,
    private val api: CommunityApi,
    private val client: OkHttpClient,
    private val currentVersionCode: () -> Int,
    private val channel: String = "stable",
) {
    suspend fun check(): Outcome<UpdateStatus> = withContext(Dispatchers.IO) {
        val current = currentVersionCode().toLong()
        when (val response = api.checkUpdate(current, channel = channel)) {
            is Outcome.Failure -> response
            is Outcome.Success -> Outcome.success(response.value.toStatus(current))
        }
    }

    suspend fun download(
        release: UpdateRelease,
        onProgress: (bytesRead: Long, total: Long) -> Unit,
    ): Outcome<File> = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, "pangguai-${release.versionCode}.apk")
        val partial = File(dir, "pangguai-${release.versionCode}.apk.part")
        runCatching {
            partial.delete()
            val request = Request.Builder().url(release.downloadUrl).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Outcome.failure(AppError.Server(response.code, "download_failed", "下载安装包失败"))
                }
                val total = response.body?.contentLength()?.takeIf { it > 0 } ?: release.sizeBytes
                var read = 0L
                response.body?.byteStream()?.use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val chunk = input.read(buffer)
                            if (chunk <= 0) break
                            output.write(buffer, 0, chunk)
                            read += chunk
                            onProgress(read, total)
                        }
                    }
                }
            }
            val digest = partial.sha256Hex()
            when (
                val verified = UpdateVerifier.verifyArtifact(
                    actualSize = partial.length(),
                    actualSha256 = digest,
                    expectedSize = release.sizeBytes,
                    expectedSha256 = release.sha256,
                )
            ) {
                is Outcome.Failure -> {
                    partial.delete()
                    verified
                }
                is Outcome.Success -> {
                    if (target.exists()) target.delete()
                    val moved = partial.renameTo(target)
                    if (!moved) {
                        partial.delete()
                        Outcome.failure(AppError.Unknown("无法保存安装包"))
                    } else {
                        when (val identity = verifyPackageIdentity(target)) {
                            is Outcome.Failure -> {
                                target.delete()
                                identity
                            }
                            is Outcome.Success -> Outcome.success(target)
                        }
                    }
                }
            }
        }.getOrElse { error ->
            partial.delete()
            PgLogger.w("update", "download failed: ${error.javaClass.simpleName}")
            Outcome.failure(AppError.Network("下载安装包失败：${error.message ?: error.javaClass.simpleName}", error))
        }
    }

    fun verifyPackageIdentity(apk: File): Outcome<Unit> {
        val pm = context.packageManager
        val installed = runCatching {
            pm.getPackageInfo(context.packageName, PACKAGE_FLAGS)
        }.getOrNull() ?: return Outcome.failure(AppError.Unknown("无法读取当前应用信息"))

        val archive = runCatching {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apk.absolutePath, PACKAGE_FLAGS)
        }.getOrNull() ?: return Outcome.failure(AppError.InvalidInput("无法解析下载的安装包"))

        return UpdateVerifier.verifyPackageIdentity(
            installedPackageName = context.packageName,
            installedVersionCode = installed.longVersionCode(),
            installedSignerSha256 = installed.signerDigests(),
            archivePackageName = archive.packageName,
            archiveVersionCode = archive.longVersionCode(),
            archiveSignerSha256 = archive.signerDigests(),
        )
    }

    private fun ReleaseDto.toRelease(): UpdateRelease = UpdateRelease(
        versionCode = versionCode,
        versionName = versionName,
        sha256 = sha256,
        sizeBytes = size,
        downloadUrl = downloadUrl,
        notes = notes,
    )

    private fun UpdateResponseDto.toStatus(current: Long): UpdateStatus = UpdateStatus(
        updateAvailable = updateAvailable,
        currentVersionCode = current,
        release = latest?.toRelease(),
    )

    private companion object {
        const val PACKAGE_FLAGS = PackageManager.GET_SIGNING_CERTIFICATES
    }
}

/** Streams the file through SHA-256 so a large APK is never loaded into memory at once. */
private fun File.sha256Hex(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

@Suppress("DEPRECATION")
private fun PackageInfo.longVersionCode(): Long =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) longVersionCode else versionCode.toLong()

@Suppress("DEPRECATION")
private fun PackageInfo.signerDigests(): Set<String> {
    val signatures = signingInfo?.apkContentsSigners ?: signatures.orEmpty()
    return signatures.mapTo(mutableSetOf()) { signature ->
        UpdateVerifier.sha256(signature.toByteArray())
    }
}
