package com.plugin.compass

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

internal object ApkUpdates {
    private const val RELEASE = "https://github.com/abdullahkaraman/ezan-vakti/releases/download/android-latest/"
    private const val APK_URL = RELEASE + "Ezan-Vakti-arm64.apk"
    private const val LAST_CHECK = "lastAutomaticCheck"
    private const val CACHED_APK = "cachedApk"
    private const val CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L
    private const val APK_SIZE_LIMIT = 150L * 1024 * 1024
    private val downloadHosts = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
    private val sha256Pattern = Regex("[0-9a-f]{64}")
    private val apkNamePattern = Regex("([1-9][0-9]*)-([0-9a-f]{64})\\.apk")
    private val worker = Executors.newSingleThreadExecutor()
    private val offeredApks = mutableSetOf<File>()

    private data class Update(val versionCode: Long, val sha256: String) {
        val fileName get() = "$versionCode-$sha256.apk"
    }

    private class UpdateError(message: String) : IOException(message)

    fun check(activity: Activity, manual: Boolean, completion: (String) -> Unit) {
        val context = activity.applicationContext
        worker.execute {
            val result = try {
                check(context, manual)
            } catch (error: UpdateError) {
                error.message ?: "Güncelleme doğrulanamadı."
            } catch (_: Exception) {
                "Güncelleme kontrol edilemedi. Daha sonra tekrar deneyin."
            }
            activity.runOnUiThread { completion(result) }
        }
    }

    fun install(activity: Activity, completion: (String) -> Unit) {
        val context = activity.applicationContext
        worker.execute {
            val file = try {
                cachedUpdate(context, installedPackage(context))
            } catch (_: Exception) {
                null
            }
            if (file != null) offeredApks.add(file)
            activity.runOnUiThread {
                val result = if (file == null) {
                    "Kurulabilecek doğrulanmış bir güncelleme bulunamadı."
                } else {
                    try {
                        openInstaller(activity, file)
                    } catch (_: Exception) {
                        "Android paket yükleyicisi açılamadı."
                    }
                }
                completion(result)
            }
        }
    }

    private fun check(context: Context, manual: Boolean): String {
        val installed = installedPackage(context)
        val preferences = context.getSharedPreferences("apkUpdates", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val sinceLastCheck = now - preferences.getLong(LAST_CHECK, 0L)
        if (!manual && sinceLastCheck in 0 until CHECK_INTERVAL_MS) {
            return if (cachedUpdate(context, installed) != null) "ready" else "current"
        }
        if (!manual) preferences.edit().putLong(LAST_CHECK, now).apply()

        val update = readMetadata()
        if (update.versionCode <= PackageInfoCompat.getLongVersionCode(installed)) {
            preferences.edit().remove(CACHED_APK).apply()
            return "current"
        }

        val directory = File(context.cacheDir, "updates")
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create update cache")
        val apk = File(directory, update.fileName)
        if (!verified(context, installed, update, apk)) {
            val incoming = File.createTempFile("download-", ".apk", directory)
            try {
                fetch(APK_URL) { input -> incoming.outputStream().use { copyLimited(input, it, APK_SIZE_LIMIT) } }
                if (!verified(context, installed, update, incoming)) {
                    throw UpdateError("İndirilen güncelleme doğrulanamadı.")
                }
                if (!incoming.renameTo(apk)) throw IOException("Cannot save update APK")
            } finally {
                incoming.delete()
            }
        }
        preferences.edit().putString(CACHED_APK, update.fileName).apply()
        // The installer may still need to open a content URI from an earlier request.
        directory.listFiles()?.filter { it != apk && it !in offeredApks }?.forEach { it.delete() }
        return "ready"
    }

    private fun readMetadata(): Update {
        val bytes = ByteArrayOutputStream()
        fetch(RELEASE + "update.json") { copyLimited(it, bytes, 16 * 1024L) }
        val metadata = JSONObject(bytes.toString(Charsets.UTF_8.name()))
        val version = metadata.get("versionCode")
        val versionCode = when (version) {
            is Int -> version.toLong()
            is Long -> version
            else -> 0L
        }
        val versionName = metadata.opt("versionName") as? String
        val sha256 = metadata.opt("sha256") as? String
        if (versionCode <= 0 || versionName.isNullOrBlank() || sha256 == null ||
            !sha256Pattern.matches(sha256) || metadata.opt("url") != APK_URL
        ) {
            throw UpdateError("Güncelleme bilgileri geçersiz.")
        }
        return Update(versionCode, sha256)
    }

    private fun cachedUpdate(context: Context, installed: PackageInfo): File? {
        val preferences = context.getSharedPreferences("apkUpdates", Context.MODE_PRIVATE)
        val name = preferences.getString(CACHED_APK, null) ?: return null
        val match = apkNamePattern.matchEntire(name) ?: return null
        val version = match.groupValues[1].toLongOrNull() ?: return null
        if (version <= PackageInfoCompat.getLongVersionCode(installed)) return null
        val apk = File(context.cacheDir, "updates/$name")
        return apk.takeIf { verified(context, installed, Update(version, match.groupValues[2]), it) }
    }

    @Suppress("DEPRECATION")
    private fun installedPackage(context: Context): PackageInfo =
        context.packageManager.getPackageInfo(context.packageName, signingFlags())

    @Suppress("DEPRECATION")
    private fun signingFlags(): Int = if (Build.VERSION.SDK_INT >= 28) {
        PackageManager.GET_SIGNING_CERTIFICATES
    } else {
        PackageManager.GET_SIGNATURES
    }

    @Suppress("DEPRECATION")
    private fun signers(pkg: PackageInfo): Set<Signature> = if (Build.VERSION.SDK_INT >= 28) {
        pkg.signingInfo?.apkContentsSigners.orEmpty().toSet()
    } else {
        pkg.signatures.orEmpty().toSet()
    }

    @Suppress("DEPRECATION")
    private fun verified(context: Context, installed: PackageInfo, update: Update, file: File): Boolean {
        if (!file.isFile || file.length() !in 1..APK_SIZE_LIMIT) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        if (digest.digest().joinToString("") { "%02x".format(it) } != update.sha256) return false
        val archive = context.packageManager.getPackageArchiveInfo(file.absolutePath, signingFlags()) ?: return false
        val installedSigners = signers(installed)
        return archive.packageName == context.packageName &&
            PackageInfoCompat.getLongVersionCode(archive) == update.versionCode &&
            installedSigners.isNotEmpty() && signers(archive) == installedSigners
    }

    private fun openInstaller(activity: Activity, file: File): String {
        if (Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
            activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
            return "permission"
        }
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.updates", file)
        activity.startActivity(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
        return "installing"
    }

    private fun fetch(address: String, consume: (InputStream) -> Unit) {
        var url = URL(address)
        repeat(5) {
            if (url.protocol != "https" || url.host !in downloadHosts || url.userInfo != null || url.port !in listOf(-1, 443)) {
                throw IOException("Unexpected update host")
            }
            val connection = url.openConnection() as HttpsURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.useCaches = false
            try {
                when (connection.responseCode) {
                    200 -> {
                        connection.inputStream.use(consume)
                        return
                    }
                    301, 302, 303, 307, 308 -> {
                        val location = connection.getHeaderField("Location") ?: throw IOException("Missing redirect location")
                        url = URL(url, location)
                    }
                    else -> throw IOException("Server rejected update request")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Too many update redirects")
    }

    private fun copyLimited(input: InputStream, output: OutputStream, limit: Long) {
        var remaining = limit
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return
            remaining -= read
            if (remaining < 0) throw UpdateError("Güncelleme dosyası beklenenden büyük.")
            output.write(buffer, 0, read)
        }
    }
}
