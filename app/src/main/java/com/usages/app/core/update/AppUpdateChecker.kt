package com.usages.app.core.update

import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request

data class AppReleaseInfo(
    val versionTag: String,
    val releaseTitle: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkDownloadUrl: String?,
    val apkName: String?,
    val apkSizeBytes: Long?
)

data class AppUpdateCheckResult(
    val currentVersion: String,
    val latestRelease: AppReleaseInfo,
    val hasUpdate: Boolean
)

object AppUpdateChecker {

    const val LATEST_RELEASE_API_URL =
        "https://api.github.com/repos/Martin-ding0918/Usages/releases/latest"

    private val json = Json { ignoreUnknownKeys = true }

    fun fetchLatestRelease(
        client: OkHttpClient,
        currentVersion: String,
        apiUrl: String = LATEST_RELEASE_API_URL
    ): AppUpdateCheckResult {
        val req = Request.Builder()
            .url(apiUrl)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Usages-Android/$currentVersion")
            .build()

        val body = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("检查更新失败 (HTTP ${resp.code})")
            }
            resp.body?.string().orEmpty()
        }

        val info = parseLatestReleaseJson(body)
        return AppUpdateCheckResult(
            currentVersion = currentVersion,
            latestRelease = info,
            hasUpdate = isNewerVersion(info.versionTag, currentVersion)
        )
    }

    fun parseLatestReleaseJson(rawJson: String): AppReleaseInfo {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val tagName = root["tag_name"]?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: error("无法解析远程版本号")
        val title = root["name"]?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isNotBlank() } ?: "Usages $tagName"
        val notes = root["body"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val htmlUrl = root["html_url"]?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: "https://github.com/Martin-ding0918/Usages/releases/tag/$tagName"

        val assets = root["assets"]?.jsonArray.orEmpty().mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val url = obj["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val size = obj["size"]?.jsonPrimitive?.longOrNull
            Triple(name, url, size)
        }

        val chosenAsset = assets.firstOrNull { (name, _, _) ->
            val lower = name.lowercase()
            lower.endsWith(".apk") && lower.contains("universal") && lower.contains("release") && !lower.contains("unsigned")
        } ?: assets.firstOrNull { (name, _, _) ->
            val lower = name.lowercase()
            lower.endsWith(".apk") && lower.contains("arm64") && lower.contains("release") && !lower.contains("unsigned")
        } ?: assets.firstOrNull { (name, _, _) ->
            val lower = name.lowercase()
            lower.endsWith(".apk") && lower.contains("release") && !lower.contains("unsigned")
        } ?: assets.firstOrNull { (name, _, _) ->
            val lower = name.lowercase()
            lower.endsWith(".apk") && !lower.contains("debug")
        }

        return AppReleaseInfo(
            versionTag = tagName,
            releaseTitle = title,
            releaseNotes = notes,
            htmlUrl = htmlUrl,
            apkDownloadUrl = chosenAsset?.second,
            apkName = chosenAsset?.first,
            apkSizeBytes = chosenAsset?.third
        )
    }

    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        val remoteParts = normalizeVersionParts(remoteTag)
        val currentParts = normalizeVersionParts(currentVersion)
        val maxLen = maxOf(remoteParts.size, currentParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }

    private fun normalizeVersionParts(raw: String): List<Int> {
        val cleaned = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
        return cleaned.split('.').map { part ->
            part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        }
    }
}
