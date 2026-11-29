package space.ondavi.android

import android.content.Context
import androidx.core.content.pm.PackageInfoCompat
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

internal data class AndroidReleaseNotes(
    val version: AndroidReleaseVersion,
    val date: String,
    val sections: List<AndroidReleaseSection>
)

internal data class AndroidReleaseSection(val title: String, val items: List<String>)

internal class AndroidReleaseHistory(context: Context) {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences("android_release_notes", Context.MODE_PRIVATE)
    private val installed = app.packageManager.getPackageInfo(app.packageName, 0)
    private val installedCode = PackageInfoCompat.getLongVersionCode(installed)

    fun all(): List<AndroidReleaseNotes> = try {
        app.assets.open("android-release-notes.json").bufferedReader().use { document ->
            parseAndroidReleaseNotes(document.readText()).filter { it.version.code <= installedCode }
        }
    } catch (_: IOException) {
        emptyList()
    } catch (_: JSONException) {
        emptyList()
    }

    fun unseen(): List<AndroidReleaseNotes> {
        val seen = preferences.getLong("seen_version_code", 0L)
        val wasUpdated = installed.lastUpdateTime > installed.firstInstallTime
        if (!wasUpdated && seen == 0L) {
            acknowledge()
            return emptyList()
        }
        return unseenAndroidReleaseNotes(all(), installedCode, seen, wasUpdated)
    }

    fun acknowledge() {
        if (installedCode > preferences.getLong("seen_version_code", 0L)) {
            preferences.edit().putLong("seen_version_code", installedCode).apply()
        }
    }
}

internal fun parseAndroidReleaseNotes(document: String): List<AndroidReleaseNotes> {
    val entries = JSONObject(document).optJSONArray("entries") ?: return emptyList()
    return (0 until entries.length()).mapNotNull { entryIndex ->
        val entry = entries.optJSONObject(entryIndex) ?: return@mapNotNull null
        val version = AndroidReleaseVersion.parse(entry.optString("version")) ?: return@mapNotNull null
        val groups = entry.optJSONArray("sections") ?: return@mapNotNull null
        val sections = (0 until groups.length()).mapNotNull { groupIndex ->
            val group = groups.optJSONObject(groupIndex) ?: return@mapNotNull null
            val title = (group.opt("title") as? String)?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            val nodes = group.optJSONArray("items") ?: return@mapNotNull null
            val items = (0 until nodes.length()).mapNotNull { index ->
                (nodes.opt(index) as? String)?.trim()?.takeIf(String::isNotEmpty)
            }
            if (items.isEmpty()) null else AndroidReleaseSection(title, items)
        }
        val date = (entry.opt("date") as? String).orEmpty()
        if (sections.isEmpty()) null else AndroidReleaseNotes(version, date, sections)
    }.distinctBy { it.version.code }.sortedByDescending { it.version.code }
}

internal fun unseenAndroidReleaseNotes(
    entries: List<AndroidReleaseNotes>,
    installedCode: Long,
    seenCode: Long,
    wasUpdated: Boolean
): List<AndroidReleaseNotes> {
    if (!wasUpdated || installedCode <= seenCode) return emptyList()
    return entries.filter { notes ->
        val code = notes.version.code
        if (seenCode == 0L) code == installedCode else code in (seenCode + 1)..installedCode
    }
}
