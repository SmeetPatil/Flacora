package app.flacora.android.engine

import android.content.Context
import app.flacora.android.core.AppPaths
import app.flacora.android.core.ExtensionPackageStore
import app.flacora.android.core.Extensions
import app.flacora.android.core.InstalledExtension
import app.flacora.android.core.Manifest
import kotlinx.serialization.json.Json
import java.io.File

object BuiltInExtensions {
    private val json = Json { ignoreUnknownKeys = true }

    val SUPPORTED_IDS: Set<String> = setOf(
        "odesli",
        "squigly",
        "lrclib",
        "betterlyrics",
        "lyricsplus",
        "lrc-red",
        "musicbrainz",
        "deezer-web",
        "apple-web",
        "spotify-web",
        "tidal-web",
        "qobuz-web",
        "ytmusic-web",
        "amazon-web",
        "odskyler",
        "monochrome",
        "flacdownloader",
        "lucida",
        "doubledouble",
        "cyan-dl",
    )

    fun loadBundledManifests(context: Context): List<Manifest> {
        return try {
            val raw = context.assets.open("manifests.json").bufferedReader().use { it.readText() }
            val list = json.decodeFromString<List<Manifest>>(raw)
            list.filter { it.id in SUPPORTED_IDS }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun seedIfNeeded(context: Context, paths: AppPaths): Int {
        val marker = paths.builtInDisabledMarker()
        if (marker.exists()) return 0
        val count = installBuiltInPack(context, paths)
        if (count > 0) {
            paths.root.mkdirs()
            marker.writeText("1")
        }
        return count
    }

    fun installBuiltInPack(context: Context, paths: AppPaths): Int {
        val manifests = loadBundledManifests(context)
        val extRoot = paths.extensionsDir()
        extRoot.mkdirs()
        var installed = 0
        for (manifest in manifests) {
            val target = paths.extensionDir(manifest.id)
            if (File(target, ".android-builtin").isFile &&
                File(target, "extension.json").isFile &&
                Extensions.parseManifest(File(target, "extension.json").readText()).isSuccess
            ) {
                continue
            }
            target.mkdirs()
            val withAndroid = manifest.copy(
                executable = manifest.executable + ("android" to "android/${manifest.id}"),
            )
            val jsonText = json.encodeToString(Manifest.serializer(), withAndroid)
            ExtensionPackageStore.writeAtomic(File(target, "extension.json"), jsonText.toByteArray(Charsets.UTF_8))
            File(target, ".android-builtin").writeText("1")
            installed++
        }
        return installed
    }

    fun restoreMissingBuiltIns(context: Context, paths: AppPaths): List<InstalledExtension> {
        installBuiltInPack(context, paths)
        return ExtensionPackageStore.loadInstalled(paths, SUPPORTED_IDS)
    }
}
