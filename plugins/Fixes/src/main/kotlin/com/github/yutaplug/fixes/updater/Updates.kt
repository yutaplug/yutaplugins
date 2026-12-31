package com.github.yutaplug.fixes.updater

import android.os.Build
import com.aliucord.Constants
import com.aliucord.utils.SemVer
import org.json.JSONObject
import java.util.regex.Pattern

/** One plugin's entry in its repository's updater.json. */
internal class PluginBuild(
    val version: String,
    val build: String,
    val crc32: Long?,
    val changelog: String?,
    val changelogMedia: String?,
    val minimumDiscordVersion: Int,
    val minimumAliucordVersion: String?,
    val minimumApiLevel: Int,
) {
    companion object {
        fun parse(json: JSONObject): PluginBuild? {
            val version = json.optString("version", "")
            val build = json.optString("build", "")
            if (version.isEmpty() || build.isEmpty()) return null
            return PluginBuild(
                version = version,
                build = build,
                crc32 = json.optString("buildCrc32", "").takeIf { it.isNotEmpty() }?.toLongOrNull(16),
                changelog = json.optNullableString("changelog"),
                changelogMedia = json.optNullableString("changelogMedia"),
                minimumDiscordVersion = json.optInt("minimumDiscordVersion", 0),
                minimumAliucordVersion = json.optNullableString("minimumAliucordVersion"),
                // Aliucord's default before this field existed.
                minimumApiLevel = json.optInt("minimumApiLevel", 24),
            )
        }
    }
}

internal class PluginUpdate(
    val name: String,
    /** The zip's name in the plugins folder, without `.zip`. */
    val fileName: String,
    val currentVersion: String,
    val build: PluginBuild,
    val repo: String?,
    latestCore: String?,
) {
    /** Why this update can't be installed yet, or null if it can. */
    val blockedReason: String? = when {
        build.minimumDiscordVersion > Versions.discord ->
            "Needs a newer Discord base. Reinstall Aliucord with Aliucord Manager first."
        build.minimumApiLevel > Build.VERSION.SDK_INT ->
            "Needs Android API ${build.minimumApiLevel} or newer."
        Versions.newer(build.minimumAliucordVersion, Versions.core) -> {
            val min = build.minimumAliucordVersion
            if (latestCore != null && !Versions.newer(min, latestCore)) {
                "Needs Aliucord $min. Update Aliucord first."
            } else {
                "Needs Aliucord $min or newer."
            }
        }
        else -> null
    }

    val canInstall: Boolean get() = blockedReason == null

    /** When the new build was published (its zip's last commit on GitHub), or null if unknown. */
    @Volatile
    var releaseDate: Long? = null

    /** Only the changelog entries newer than the installed version. */
    val newChangelog: String? get() = Changelogs.since(build.changelog, currentVersion)
}

internal class CoreUpdate(
    val currentVersion: String,
    val latestVersion: String,
    /** Why the update needs Aliucord Manager instead, or null if it can be downloaded here. */
    val reinstallReason: String?,
)

internal class PluginInfo(
    val name: String,
    val version: String,
    val repo: String?,
    /** The full changelog, from GitHub when listed there, else from the installed plugin. */
    val changelog: String? = null,
    val changelogMedia: String? = null,
    /** A newer version already in the plugins folder that loads after a restart, or null. */
    val pendingVersion: String? = null,
)

internal class CheckResult(
    val time: Long,
    val core: CoreUpdate?,
    /** The latest Aliucord version on GitHub, whether or not it's newer. */
    val latestCore: String?,
    val coreError: String?,
    val plugins: List<PluginUpdate>,
    val upToDate: List<PluginInfo>,
    /** Plugin name to the reason its update couldn't be checked. */
    val errors: Map<String, String>,
    /** Plugins without an updater URL. */
    val untracked: List<PluginInfo>,
    /** Plugins the user chose not to check, by name. */
    val ignored: List<PluginInfo> = emptyList(),
) {
    val count: Int get() = plugins.size + (if (core != null) 1 else 0)

    /** This result with the plugins named in [names] moved to [ignored]. */
    fun withIgnored(names: Collection<String>): CheckResult {
        val moved = ArrayList(ignored.filter { it.name in names })
        plugins.filter { it.name in names }.forEach { moved.add(PluginInfo(it.name, it.currentVersion, it.repo)) }
        (upToDate + untracked).filter { it.name in names }.forEach { moved.add(it) }
        errors.keys.filter { it in names && moved.none { m -> m.name == it } }.forEach { moved.add(PluginInfo(it, "?", null)) }
        moved.sortBy { it.name.lowercase() }
        return CheckResult(
            time, core, latestCore, coreError,
            plugins.filter { it.name !in names },
            upToDate.filter { it.name !in names },
            errors.filterKeys { it !in names },
            untracked.filter { it.name !in names },
            moved.distinctBy { it.name },
        )
    }
}

internal object Versions {
    /** The running Aliucord version. Read at runtime: `BuildConfig.VERSION` is inlined at compile time. */
    val core: String by lazy {
        try {
            Class.forName("com.aliucord.BuildConfig").getField("VERSION").get(null) as String
        } catch (_: Throwable) {
            "0.0.0"
        }
    }

    val discord: Int by lazy {
        try {
            Constants::class.java.getField("DISCORD_VERSION").getInt(null)
        } catch (_: Throwable) {
            126021
        }
    }

    fun parse(version: String?): SemVer? = if (version == null) null else SemVer.parseOrNull(version.trim().removePrefix("v"))

    /** Whether [a] is a newer version than [b]. Unparseable versions are never newer. */
    fun newer(a: String?, b: String?): Boolean {
        val va = parse(a) ?: return false
        val vb = parse(b) ?: SemVer.Zero
        return va > vb
    }
}

internal object Changelogs {
    private val VERSION_HEADER = Pattern.compile("^#{1,3}\\s*v?(\\d+(?:\\.\\d+){1,2})\\b.*$")
    private val NEWLINE = Pattern.compile("\\r?\\n")

    /** The sections of a `# 1.0.0`-style [changelog] newer than [installed]; the whole changelog if it has no such headers. */
    fun since(changelog: String?, installed: String?): String? {
        if (changelog == null || changelog.trim().isEmpty()) return null
        val out = StringBuilder()
        var sawHeader = false
        var keep = true
        for (line in NEWLINE.split(changelog)) {
            val m = VERSION_HEADER.matcher(line.trim())
            if (m.matches()) {
                sawHeader = true
                keep = Versions.newer(m.group(1), installed)
            }
            if (keep) out.append(line).append('\n')
        }
        val result = out.toString().trim()
        return if (!sawHeader || result.isEmpty()) changelog.trim() else result
    }

    /**
     * [changelog] for a list of several updates: each version's header starts with [name], and other headers are left
     * out. When it doesn't start with [to], the version that was installed, a header for that goes first, with [date].
     */
    fun named(name: String, to: String, changelog: String, date: () -> String?): String {
        val out = StringBuilder()
        for (raw in NEWLINE.split(changelog)) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val m = VERSION_HEADER.matcher(line)
            val version = if (m.matches()) m.group(1)!! else null
            if (version == null && line.startsWith("#")) continue
            if (out.length == 0 && (version == null || short(version) != short(to))) {
                out.append("# ").append(name).append(' ').append(to)
                date()?.let { out.append(" · ").append(it) }
                out.append('\n')
                if (version != null) out.append(NONE).append('\n')
            }
            if (version == null) {
                out.append(raw).append('\n')
            } else {
                if (out.length > 0) out.append('\n')
                out.append("# ").append(name).append(' ').append(line, m.start(1), line.length).append('\n')
            }
        }
        return out.toString().trim()
    }

    /** "1.0", "v1.0" and "1.0.0" are the same version. */
    private fun short(version: String): String {
        var result = version.trim().removePrefix("v")
        while (result.endsWith(".0")) result = result.removeSuffix(".0")
        return result
    }

    /** Shown for a version without a changelog. */
    const val NONE = "* No changelog was published for this version."

    /** The first few bullet points of [changelog], for a short preview. */
    fun preview(changelog: String?, max: Int): List<String> {
        if (changelog == null) return emptyList()
        val result = ArrayList<String>()
        for (raw in NEWLINE.split(changelog)) {
            val line = raw.trim()
            // Not the version, nor the heading of a group of changes ("**Backports:**").
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("**") && line.endsWith(":**")) continue
            result.add(line.removePrefix("* ").removePrefix("- ").removePrefix("+ "))
            if (result.size >= max) break
        }
        return result
    }
}

private fun JSONObject.optNullableString(key: String): String? =
    if (isNull(key)) null else optString(key, "").takeIf { it.isNotEmpty() }
