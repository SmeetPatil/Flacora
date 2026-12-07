package app.flacora.android.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class FlacStreamInfo(
    val sampleRate: Int,
    val bitsPerSample: Int,
    val channels: Int,
    val totalSamples: Long,
) {
    val durationSecs: Long?
        get() = if (sampleRate > 0) totalSamples / sampleRate else null
}

data class FlacPicture(
    val pictureType: Int,
    val mimeType: String,
    val description: String,
    val width: Int,
    val height: Int,
    val colorDepth: Int,
    val colorCount: Int,
    val data: ByteArray,
) {
    companion object {
        const val TYPE_OTHER = 0
        const val TYPE_COVER_FRONT = 3
    }
}

data class FlacMetadata(
    val streamInfo: FlacStreamInfo?,
    val vendor: String,
    val comments: List<Pair<String, String>>,
    val pictures: List<FlacPicture>,
) {
    fun getVorbis(key: String): List<String> {
        val upper = key.uppercase()
        return comments.filter { it.first.uppercase() == upper }.map { it.second }
    }

    fun frontPicture(): FlacPicture? {
        return pictures.firstOrNull { it.pictureType == FlacPicture.TYPE_COVER_FRONT }
            ?: pictures.firstOrNull()
    }
}

/**
 * Pure-Kotlin FLAC metadata parser and writer (equivalent to Rust's `metaflac`).
 * Preserves audio frames untouched and writes updated metadata atomically.
 */
object FlacCodec {
    private val FLAC_MAGIC = byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte())
    private const val BLOCK_STREAMINFO = 0
    private const val BLOCK_PADDING = 1
    private const val BLOCK_VORBIS_COMMENT = 4
    private const val BLOCK_PICTURE = 6

    private data class RawBlock(
        val type: Int,
        val payload: ByteArray,
    )

    fun readMetadata(file: File): FlacMetadata? {
        if (!file.isFile) return null
        return try {
            file.inputStream().buffered().use { input ->
                val magic = ByteArray(4)
                if (input.read(magic) != 4 || !magic.contentEquals(FLAC_MAGIC)) return null

                var streamInfo: FlacStreamInfo? = null
                var vendor = "Flacora"
                val comments = mutableListOf<Pair<String, String>>()
                val pictures = mutableListOf<FlacPicture>()

                while (true) {
                    val header = ByteArray(4)
                    if (input.read(header) != 4) break
                    val first = header[0].toInt() and 0xFF
                    val isLast = (first and 0x80) != 0
                    val blockType = first and 0x7F
                    val length = ((header[1].toInt() and 0xFF) shl 16) or
                        ((header[2].toInt() and 0xFF) shl 8) or
                        (header[3].toInt() and 0xFF)
                    if (length < 0 || length > 32 * 1024 * 1024) break

                    when (blockType) {
                        BLOCK_STREAMINFO, BLOCK_VORBIS_COMMENT, BLOCK_PICTURE -> {
                            val payload = ByteArray(length)
                            var read = 0
                            while (read < length) {
                                val n = input.read(payload, read, length - read)
                                if (n <= 0) break
                                read += n
                            }
                            if (read != length) break
                            when (blockType) {
                                BLOCK_STREAMINFO -> streamInfo = parseStreamInfo(payload)
                                BLOCK_VORBIS_COMMENT -> {
                                    val (v, parsed) = parseVorbisComment(payload)
                                    vendor = v
                                    comments.addAll(parsed)
                                }
                                BLOCK_PICTURE -> parsePicture(payload)?.let { pictures.add(it) }
                            }
                        }
                        else -> {
                            var skipped = 0L
                            while (skipped < length) {
                                val s = input.skip(length - skipped)
                                if (s <= 0) break
                                skipped += s
                            }
                        }
                    }
                    if (isLast) break
                }
                FlacMetadata(streamInfo, vendor, comments, pictures)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun readTagMap(file: File): Map<String, List<String>> {
        val meta = readMetadata(file) ?: return emptyMap()
        return meta.comments.groupBy({ it.first.uppercase() }, { it.second })
    }

    fun writeTags(
        file: File,
        tags: Map<String, String>,
        coverBytes: ByteArray? = null,
        coverMime: String? = null,
    ): Result<Unit> {
        if (!file.isFile) return Result.failure(IOException("FLAC file not found"))
        return try {
            val allBytes = file.readBytes()
            if (allBytes.size < 4 || !allBytes.copyOfRange(0, 4).contentEquals(FLAC_MAGIC)) {
                return Result.failure(IOException("Not a valid FLAC file"))
            }
            var offset = 4
            val preservedBlocks = mutableListOf<RawBlock>()
            var existingVendor = "Flacora"
            val existingComments = mutableListOf<Pair<String, String>>()
            val existingPictures = mutableListOf<ByteArray>()

            while (offset + 4 <= allBytes.size) {
                val first = allBytes[offset].toInt() and 0xFF
                val isLast = (first and 0x80) != 0
                val blockType = first and 0x7F
                val length = ((allBytes[offset + 1].toInt() and 0xFF) shl 16) or
                    ((allBytes[offset + 2].toInt() and 0xFF) shl 8) or
                    (allBytes[offset + 3].toInt() and 0xFF)
                offset += 4
                if (offset + length > allBytes.size) {
                    return Result.failure(IOException("Truncated FLAC metadata block"))
                }
                val payload = allBytes.copyOfRange(offset, offset + length)
                offset += length

                when (blockType) {
                    BLOCK_VORBIS_COMMENT -> {
                        val (v, parsed) = parseVorbisComment(payload)
                        existingVendor = v
                        existingComments.addAll(parsed)
                    }
                    BLOCK_PICTURE -> existingPictures.add(payload)
                    BLOCK_PADDING -> {}
                    else -> preservedBlocks.add(RawBlock(blockType, payload))
                }
                if (isLast) break
            }
            val audioFramesStart = offset

            val normalizedUpdates = tags.entries
                .filter { it.key.isNotBlank() && it.value.isNotBlank() }
                .associate { it.key.uppercase() to it.value.trim() }

            val mergedComments = existingComments
                .filter { (k, _) -> k.uppercase() !in normalizedUpdates }
                .toMutableList()
            for ((k, v) in normalizedUpdates) {
                mergedComments.add(k to v)
            }

            val finalBlocks = mutableListOf<RawBlock>()
            finalBlocks.addAll(preservedBlocks)
            finalBlocks.add(RawBlock(BLOCK_VORBIS_COMMENT, encodeVorbisComment(existingVendor, mergedComments)))

            if (coverBytes != null && coverMime != null) {
                finalBlocks.add(
                    RawBlock(
                        BLOCK_PICTURE,
                        encodePicture(
                            FlacPicture(
                                pictureType = FlacPicture.TYPE_COVER_FRONT,
                                mimeType = coverMime,
                                description = "",
                                width = 0,
                                height = 0,
                                colorDepth = 0,
                                colorCount = 0,
                                data = coverBytes,
                            ),
                        ),
                    ),
                )
            } else {
                for (pic in existingPictures) {
                    finalBlocks.add(RawBlock(BLOCK_PICTURE, pic))
                }
            }
            finalBlocks.add(RawBlock(BLOCK_PADDING, ByteArray(4096)))

            val out = ByteArrayOutputStream(allBytes.size + 8192)
            out.write(FLAC_MAGIC)
            finalBlocks.forEachIndexed { idx, block ->
                val lastFlag = if (idx == finalBlocks.lastIndex) 0x80 else 0x00
                out.write(lastFlag or (block.type and 0x7F))
                val len = block.payload.size
                out.write((len ushr 16) and 0xFF)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
                out.write(block.payload)
            }
            out.write(allBytes, audioFramesStart, allBytes.size - audioFramesStart)

            writeAtomicBytes(file, out.toByteArray())
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun writeAtomicBytes(target: File, bytes: ByteArray) {
        val parent = target.parentFile ?: throw IOException("No parent directory")
        val temp = kotlin.io.path.createTempFile(parent.toPath(), ".flac-tag-", ".tmp").toFile()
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
    }

    private fun parseStreamInfo(payload: ByteArray): FlacStreamInfo? {
        if (payload.size < 18) return null
        val b10 = payload[10].toInt() and 0xFF
        val b11 = payload[11].toInt() and 0xFF
        val b12 = payload[12].toInt() and 0xFF
        val b13 = payload[13].toInt() and 0xFF
        val b14 = payload[14].toInt() and 0xFF
        val b15 = payload[15].toInt() and 0xFF
        val b16 = payload[16].toInt() and 0xFF
        val b17 = payload[17].toInt() and 0xFF

        val sampleRate = (b10 shl 12) or (b11 shl 4) or (b12 ushr 4)
        val channels = ((b12 ushr 1) and 0x07) + 1
        val bitsPerSample = (((b12 and 0x01) shl 4) or (b13 ushr 4)) + 1
        val totalSamples = ((b13.toLong() and 0x0F) shl 32) or
            (b14.toLong() shl 24) or
            (b15.toLong() shl 16) or
            (b16.toLong() shl 8) or
            b17.toLong()
        return FlacStreamInfo(sampleRate, bitsPerSample, channels, totalSamples)
    }

    private fun parseVorbisComment(payload: ByteArray): Pair<String, List<Pair<String, String>>> {
        if (payload.size < 8) return "Flacora" to emptyList()
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val vendorLen = buf.int.coerceIn(0, payload.size - 4)
        val vendorBytes = ByteArray(vendorLen)
        buf.get(vendorBytes)
        val vendor = vendorBytes.toString(Charsets.UTF_8)
        if (buf.remaining() < 4) return vendor to emptyList()
        val count = buf.int.coerceIn(0, 4096)
        val result = mutableListOf<Pair<String, String>>()
        for (i in 0 until count) {
            if (buf.remaining() < 4) break
            val len = buf.int
            if (len < 0 || len > buf.remaining()) break
            val entryBytes = ByteArray(len)
            buf.get(entryBytes)
            val entry = entryBytes.toString(Charsets.UTF_8)
            val eq = entry.indexOf('=')
            if (eq > 0) {
                result.add(entry.substring(0, eq) to entry.substring(eq + 1))
            }
        }
        return vendor to result
    }

    private fun encodeVorbisComment(vendor: String, comments: List<Pair<String, String>>): ByteArray {
        val out = ByteArrayOutputStream()
        fun writeIntLE(value: Int) {
            out.write(value and 0xFF)
            out.write((value ushr 8) and 0xFF)
            out.write((value ushr 16) and 0xFF)
            out.write((value ushr 24) and 0xFF)
        }
        val vendorBytes = vendor.toByteArray(Charsets.UTF_8)
        writeIntLE(vendorBytes.size)
        out.write(vendorBytes)
        writeIntLE(comments.size)
        for ((k, v) in comments) {
            val line = "$k=$v".toByteArray(Charsets.UTF_8)
            writeIntLE(line.size)
            out.write(line)
        }
        return out.toByteArray()
    }

    private fun parsePicture(payload: ByteArray): FlacPicture? {
        if (payload.size < 32) return null
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN)
        val type = buf.int
        val mimeLen = buf.int
        if (mimeLen < 0 || mimeLen > buf.remaining()) return null
        val mimeBytes = ByteArray(mimeLen)
        buf.get(mimeBytes)
        if (buf.remaining() < 4) return null
        val descLen = buf.int
        if (descLen < 0 || descLen > buf.remaining()) return null
        val descBytes = ByteArray(descLen)
        buf.get(descBytes)
        if (buf.remaining() < 20) return null
        val width = buf.int
        val height = buf.int
        val depth = buf.int
        val colors = buf.int
        val dataLen = buf.int
        if (dataLen < 0 || dataLen > buf.remaining()) return null
        val data = ByteArray(dataLen)
        buf.get(data)
        return FlacPicture(
            pictureType = type,
            mimeType = mimeBytes.toString(Charsets.UTF_8),
            description = descBytes.toString(Charsets.UTF_8),
            width = width,
            height = height,
            colorDepth = depth,
            colorCount = colors,
            data = data,
        )
    }

    private fun encodePicture(picture: FlacPicture): ByteArray {
        val mimeBytes = picture.mimeType.toByteArray(Charsets.UTF_8)
        val descBytes = picture.description.toByteArray(Charsets.UTF_8)
        val size = 4 + 4 + mimeBytes.size + 4 + descBytes.size + 16 + 4 + picture.data.size
        val buf = ByteBuffer.allocate(size).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(picture.pictureType)
        buf.putInt(mimeBytes.size)
        buf.put(mimeBytes)
        buf.putInt(descBytes.size)
        buf.put(descBytes)
        buf.putInt(picture.width)
        buf.putInt(picture.height)
        buf.putInt(picture.colorDepth)
        buf.putInt(picture.colorCount)
        buf.putInt(picture.data.size)
        buf.put(picture.data)
        return buf.array()
    }
}
