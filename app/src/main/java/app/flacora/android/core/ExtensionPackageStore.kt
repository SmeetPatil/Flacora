package app.flacora.android.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.zip.ZipInputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class AppPaths(
    val root: File,
    val defaultDownloadsDir: File,
) {
    fun extensionsDir(): File = File(root, "extensions")
    fun extensionDir(id: String): File = File(extensionsDir(), id)
    fun dataDir(id: String): File = File(File(root, "data"), id)
    fun settingsFile(): File = File(root, "settings.json")
    fun historyFile(): File = File(root, "history.json")
    fun coversDir(): File = File(root, "covers")
    fun lockFile(): File = File(root, ".flacora.lock")
    fun builtInDisabledMarker(): File = File(root, ".builtin-seeded")
}

@Serializable
enum class ThemeMode(val key: String, val label: String) {
    @SerialName("system") SYSTEM("system", "System"),
    @SerialName("light") LIGHT("light", "Light"),
    @SerialName("dark") DARK("dark", "Dark");

    companion object {
        val ALL = entries
    }
}

@Serializable
enum class ThemePreset(val key: String, val label: String, val alwaysDark: Boolean = false) {
    @SerialName("neutral") NEUTRAL("neutral", "Neutral"),
    @SerialName("butter") BUTTER("butter", "Butter"),
    @SerialName("chocolate") CHOCOLATE("chocolate", "Chocolate"),
    @SerialName("gothic") GOTHIC("gothic", "Gothic", alwaysDark = true),
    @SerialName("matcha") MATCHA("matcha", "Matcha"),
    @SerialName("stone") STONE("stone", "Stone"),
    @SerialName("y2k") Y2K("y2k", "Y2K");

    companion object {
        val ALL = entries
    }
}

@Serializable
data class AppSettings(
    val output: String = "",
    val outputTreeUri: String? = null,
    val layout: OutputLayout = OutputLayout(),
    @SerialName("auto_tag") val autoTag: Boolean = false,
    @SerialName("max_concurrent_jobs") val maxConcurrentJobs: Int = 1,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    @SerialName("theme_preset") val themePreset: ThemePreset = ThemePreset.NEUTRAL,
    val preferred: Map<String, String> = emptyMap(),
    val options: Map<String, String> = emptyMap(),
)

sealed class ExtensionStatus {
    data object Online : ExtensionStatus()
    data object Degraded : ExtensionStatus()
    data class Offline(val reason: String) : ExtensionStatus()
    data class Unknown(val reason: String) : ExtensionStatus()
    data class Services(val services: List<String>) : ExtensionStatus()
}

data class ToolsInfo(
    val flacEngine: String = "Built-in FLAC Codec v1.0",
    val webViewEngine: String? = null,
    val storageReady: Boolean = true,
)

object ExtensionPackageStore {
    const val PACKAGE_EXT = "fext"
    val PACKAGE_EXTENSIONS = setOf("fext", "flacora", "zip")

    private const val MAX_PACKAGE_ENTRIES = 256
    private const val MAX_PACKAGE_BYTES = 256L * 1024L * 1024L
    private val FEXT_HEADER = byteArrayOf(
        'F'.code.toByte(), 'E'.code.toByte(), 'X'.code.toByte(), 'T'.code.toByte(), 0x01,
    )
    private val FEXT_KEY = "Flacora extension package key v1".toByteArray(Charsets.US_ASCII)
    private const val FEXT_TAG_BYTES = 16

    private val lockMutex = Any()
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun <T> withLock(paths: AppPaths, work: () -> T): T {
        synchronized(lockMutex) {
            paths.root.mkdirs()
            RandomAccessFile(paths.lockFile(), "rw").use { raf ->
                val lock = raf.channel.lock()
                return try {
                    work()
                } finally {
                    lock.release()
                }
            }
        }
    }

    fun cleanupStaleTemps(paths: AppPaths) {
        val extDir = paths.extensionsDir()
        if (!extDir.isDirectory) return
        extDir.listFiles()?.forEach { entry ->
            val name = entry.name
            if (entry.isDirectory && (name.startsWith(".import-") || name.startsWith(".superseded-") || name.endsWith(".old"))) {
                entry.deleteRecursively()
            }
        }
    }

    fun isWritableDirectory(dir: File): Boolean {
        return runCatching {
            if (!dir.exists() && !dir.mkdirs()) return@runCatching false
            if (!dir.isDirectory) return@runCatching false
            val probe = File.createTempFile(".flacora-probe-", ".tmp", dir)
            probe.delete()
            true
        }.getOrDefault(false)
    }

    fun loadSettings(paths: AppPaths): AppSettings {
        val file = paths.settingsFile()
        val defaultOut = paths.defaultDownloadsDir.absolutePath
        if (!file.isFile) {
            return AppSettings(output = defaultOut)
        }
        return try {
            val loaded = json.decodeFromString<AppSettings>(file.readText())
            val trimmedOut = loaded.output.trim()
            val validOut = when {
                trimmedOut.isEmpty() -> defaultOut
                loaded.outputTreeUri != null -> trimmedOut
                isWritableDirectory(File(trimmedOut)) -> trimmedOut
                else -> defaultOut
            }
            loaded.copy(
                output = validOut,
                maxConcurrentJobs = loaded.maxConcurrentJobs.coerceIn(1, 4),
            )
        } catch (_: Exception) {
            backupCorrupt(file)
            AppSettings(output = defaultOut)
        }
    }

    fun saveSettings(paths: AppPaths, settings: AppSettings): Result<Unit> {
        return withLock(paths) {
            paths.root.mkdirs()
            val normalized = settings.copy(maxConcurrentJobs = settings.maxConcurrentJobs.coerceIn(1, 4))
            val payload = json.encodeToString(normalized).toByteArray(Charsets.UTF_8)
            writeAtomic(paths.settingsFile(), payload)
        }
    }

    fun backupCorrupt(file: File) {
        val base = File("${file.path}.corrupt")
        if (!base.exists()) {
            runCatching { file.copyTo(base, overwrite = false) }
            return
        }
        val stamp = System.currentTimeMillis() / 1000L
        runCatching { file.copyTo(File("${file.path}.corrupt-$stamp"), overwrite = false) }
    }

    fun loadInstalled(paths: AppPaths, builtInIds: Set<String> = emptySet()): List<InstalledExtension> {
        val dir = paths.extensionsDir()
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.filter { it.isDirectory && !it.name.contains('.') }
            ?.mapNotNull { entry ->
                val manifestFile = File(entry, "extension.json")
                if (!manifestFile.isFile) return@mapNotNull null
                val manifest = Extensions.parseManifest(manifestFile.readText()).getOrNull() ?: return@mapNotNull null
                if (manifest.id != entry.name) return@mapNotNull null
                InstalledExtension(
                    manifest = manifest,
                    dirPath = entry.absolutePath,
                    isBuiltIn = File(entry, ".android-builtin").isFile || manifest.id in builtInIds,
                )
            }
            ?.sortedBy { it.manifest.name.lowercase() }
            ?: emptyList()
    }

    fun installFromBytes(
        paths: AppPaths,
        packageBytes: ByteArray,
        canReplace: (String) -> Boolean,
        supportedBuiltInIds: Set<String>,
    ): Result<InstalledExtension> {
        return withLock(paths) {
            installLocked(paths, packageBytes, canReplace, supportedBuiltInIds)
        }
    }

    fun installFile(
        paths: AppPaths,
        packageFile: File,
        canReplace: (String) -> Boolean,
        supportedBuiltInIds: Set<String> = emptySet(),
    ): Result<InstalledExtension> {
        if (!packageFile.isFile) {
            return Result.failure(IllegalArgumentException("${packageFile.path} is not a file"))
        }
        if (packageFile.length() > MAX_PACKAGE_BYTES + 64) {
            return Result.failure(IllegalArgumentException("This package exceeds the maximum allowed size"))
        }
        return installFromBytes(paths, packageFile.readBytes(), canReplace, supportedBuiltInIds)
    }

    private fun installLocked(
        paths: AppPaths,
        packageBytes: ByteArray,
        canReplace: (String) -> Boolean,
        supportedBuiltInIds: Set<String>,
    ): Result<InstalledExtension> {
        val extRoot = paths.extensionsDir()
        extRoot.mkdirs()
        val staging = java.nio.file.Files.createTempDirectory(extRoot.toPath(), ".import-").toFile()
        try {
            unpackBytes(packageBytes, staging).onFailure { return Result.failure(it) }
            val manifestFile = File(staging, "extension.json")
            if (!manifestFile.isFile || java.nio.file.Files.isSymbolicLink(manifestFile.toPath())) {
                return Result.failure(IllegalArgumentException("This package has no extension.json"))
            }
            val manifest = Extensions.parseManifest(manifestFile.readText())
                .getOrElse { return Result.failure(it) }
            manifest.tagWriterUpdate()?.let { msg ->
                return Result.failure(IllegalStateException(msg))
            }
            Extensions.webReplacement(manifest.id)?.let { replacement ->
                if (File(paths.extensionDir(replacement), "extension.json").isFile) {
                    return Result.failure(IllegalStateException("Use the installed $replacement extension."))
                }
            }
            val alias = Extensions.legacyWebId(manifest.id)
            if (!canReplace(manifest.id) || (alias != null && !canReplace(alias))) {
                return Result.failure(IllegalStateException("${manifest.name} is in use. Try installing again when it is idle."))
            }

            // Check Android compatibility: either supported by an Android-native engine OR declares android executable/script
            val androidExe = manifest.executable["android"]
                ?: manifest.executable["android-arm64"]
                ?: manifest.executable["android-x64"]
            val hasAndroidEngine = manifest.id in supportedBuiltInIds || androidExe != null
            if (!hasAndroidEngine) {
                return Result.failure(
                    IllegalStateException(
                        "${manifest.name} only ships desktop binaries (${manifest.executable.keys.joinToString()}) and has no Android build.",
                    ),
                )
            }
            if (androidExe != null) {
                val exeFile = File(staging, androidExe)
                val stagingCanon = staging.canonicalFile
                val validExe = exeFile.isFile &&
                    !java.nio.file.Files.isSymbolicLink(exeFile.toPath()) &&
                    exeFile.canonicalFile.path.startsWith(stagingCanon.path + File.separator)
                if (!validExe) {
                    return Result.failure(IllegalStateException("The package is missing its Android module ($androidExe)"))
                }
            }

            var archived: Pair<File, File>? = null
            if (alias != null) {
                val old = paths.extensionDir(alias)
                if (File(old, "extension.json").isFile) {
                    val backup = File(extRoot, ".superseded-$alias-${System.nanoTime()}")
                    if (!old.renameTo(backup)) {
                        return Result.failure(IOException("Could not replace $alias"))
                    }
                    archived = old to backup
                }
            }
            val targetDir = paths.extensionDir(manifest.id)
            replaceDir(staging, targetDir).onFailure { err ->
                archived?.let { (old, backup) -> backup.renameTo(old) }
                return Result.failure(err)
            }
            archived?.second?.deleteRecursively()
            return Result.success(
                InstalledExtension(
                    manifest = manifest,
                    dirPath = targetDir.absolutePath,
                    isBuiltIn = manifest.id in supportedBuiltInIds,
                ),
            )
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    fun remove(paths: AppPaths, id: String): Result<Unit> {
        Extensions.validId(id).onFailure { return Result.failure(it) }
        val dir = paths.extensionDir(id)
        if (dir.exists() && !dir.deleteRecursively()) {
            return Result.failure(IOException("Could not remove $id"))
        }
        return Result.success(Unit)
    }

    fun decryptFext(bytes: ByteArray, maxBytes: Long = MAX_PACKAGE_BYTES): Result<ByteArray> {
        if (bytes.size < 4) {
            return Result.failure(IllegalArgumentException("This is not a Flacora extension package"))
        }
        val magic = bytes.copyOfRange(0, 4)
        if (!magic.contentEquals(byteArrayOf('F'.code.toByte(), 'E'.code.toByte(), 'X'.code.toByte(), 'T'.code.toByte()))) {
            return Result.success(bytes)
        }
        if (bytes.size < FEXT_HEADER.size + 12 + FEXT_TAG_BYTES) {
            return Result.failure(IllegalArgumentException("Could not read package header"))
        }
        if (bytes[4] != FEXT_HEADER[4]) {
            return Result.failure(IllegalArgumentException("This package uses an unsupported format version"))
        }
        val nonce = bytes.copyOfRange(5, 17)
        val payloadLen = bytes.size - 17
        if (payloadLen.toLong() > maxBytes + FEXT_TAG_BYTES) {
            return Result.failure(IllegalArgumentException("This package exceeds the maximum allowed size"))
        }
        val ciphertext = bytes.copyOfRange(17, bytes.size)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val keySpec = SecretKeySpec(FEXT_KEY, "AES")
            val gcmSpec = GCMParameterSpec(128, nonce)
            cipher.init(Cipher.DECRYPT_MODE, keySpec, gcmSpec)
            cipher.updateAAD(FEXT_HEADER)
            Result.success(cipher.doFinal(ciphertext))
        } catch (_: Exception) {
            Result.failure(IllegalArgumentException("Could not decrypt this package. It may be damaged."))
        }
    }

    fun unpackBytes(
        packageBytes: ByteArray,
        target: File,
        maxEntries: Int = MAX_PACKAGE_ENTRIES,
        maxBytes: Long = MAX_PACKAGE_BYTES,
    ): Result<Unit> {
        val zipBytes = decryptFext(packageBytes, maxBytes).getOrElse { return Result.failure(it) }
        return unpackZip(ByteArrayInputStream(zipBytes), target, maxEntries, maxBytes)
    }

    private fun unpackZip(input: InputStream, target: File, maxEntries: Int, maxBytes: Long): Result<Unit> {
        return try {
            target.mkdirs()
            val targetCanon = target.canonicalFile
            var entryCount = 0
            var totalBytes = 0L
            ZipInputStream(input).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entryCount++
                    if (entryCount > maxEntries) {
                        return Result.failure(IllegalArgumentException("This package contains too many files"))
                    }
                    val rawName = entry.name.replace('\\', '/')
                    val parts = rawName.split('/').filter { it.isNotEmpty() }
                    if (parts.isEmpty()) {
                        if (entry.isDirectory) continue
                        return Result.failure(IllegalArgumentException("This package contains an unsafe path"))
                    }
                    if (rawName.startsWith("/") || !parts.all(::isSafeZipComponent)) {
                        return Result.failure(IllegalArgumentException("This package contains an unsafe path"))
                    }
                    val dest = parts.fold(targetCanon) { acc, part -> File(acc, part) }
                    if (!dest.canonicalFile.path.startsWith(targetCanon.path + File.separator)) {
                        return Result.failure(IllegalArgumentException("This package contains an unsafe path"))
                    }
                    if (entry.isDirectory) {
                        dest.mkdirs()
                        continue
                    }
                    dest.parentFile?.mkdirs()
                    val buf = ByteArray(8192)
                    dest.outputStream().use { out ->
                        while (true) {
                            val n = zis.read(buf)
                            if (n <= 0) break
                            totalBytes += n
                            if (totalBytes > maxBytes) {
                                return Result.failure(IllegalArgumentException("This package exceeds the maximum allowed size"))
                            }
                            out.write(buf, 0, n)
                        }
                    }
                    zis.closeEntry()
                }
            }
            if (entryCount == 0) {
                return Result.failure(IllegalArgumentException("This is not a Flacora extension package"))
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("This is not a Flacora extension package"))
        }
    }

    fun isSafeZipComponent(part: String): Boolean {
        if (part.isEmpty() || part == "." || part == ".." || part.endsWith('.') || part.endsWith(' ') ||
            part.contains(':') || part.contains('\u0000') || part.any { it.isISOControl() }
        ) {
            return false
        }
        val stem = part.substringBefore('.').trimEnd().uppercase()
        val reserved = stem in setOf("CON", "PRN", "AUX", "NUL", "CONIN$", "CONOUT$") ||
            listOf("COM", "LPT").any { prefix ->
                stem.startsWith(prefix) && stem.removePrefix(prefix) in setOf("1", "2", "3", "4", "5", "6", "7", "8", "9")
            }
        return !reserved
    }

    private fun replaceDir(staging: File, dir: File): Result<Unit> {
        val old = File("${dir.path}.old")
        if (old.exists()) old.deleteRecursively()
        if (dir.exists() && !dir.renameTo(old)) {
            return Result.failure(IOException("The extension is in use"))
        }
        if (!staging.renameTo(dir)) {
            if (old.exists()) old.renameTo(dir)
            return Result.failure(IOException("Could not move extension into place"))
        }
        if (old.exists()) old.deleteRecursively()
        return Result.success(Unit)
    }

    fun writeAtomic(target: File, bytes: ByteArray): Result<Unit> {
        return try {
            val parent = target.parentFile ?: File(".")
            parent.mkdirs()
            val temp = kotlin.io.path.createTempFile(parent.toPath(), ".tmp-", ".atomic").toFile()
            try {
                temp.writeBytes(bytes)
                try {
                    java.nio.file.Files.move(
                        temp.toPath(),
                        target.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    )
                } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                    java.nio.file.Files.move(
                        temp.toPath(),
                        target.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    )
                }
            } finally {
                if (temp.exists()) temp.delete()
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
