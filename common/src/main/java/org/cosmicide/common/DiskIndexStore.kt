package org.cosmicide.common

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale

class DiskIndexStore(private val storeDir: File) {

    init {
        storeDir.mkdirs()
    }

    fun getOrCreateSegment(key: String, builder: () -> ByteArray): DiskIndexSegment {
        val hash = sha256(key)
        val segmentFile = storeDir.resolve("$hash.idx")
        val metaFile = storeDir.resolve("$hash.meta")

        if (segmentFile.isFile && metaFile.isFile) {
            val size = runCatching { metaFile.readText().trim().toLongOrNull() }.getOrNull()
            if (size != null && size >= 0L && segmentFile.length() == size) {
                return DiskIndexSegment(segmentFile, size)
            }
        }

        storeDir.mkdirs()
        val data = builder()
        writeAtomic(segmentFile, data)
        writeAtomic(metaFile, data.size.toString().toByteArray(Charsets.UTF_8))

        return DiskIndexSegment(segmentFile, data.size.toLong())
    }

    fun invalidate(key: String) {
        val hash = sha256(key)
        storeDir.resolve("$hash.idx").delete()
        storeDir.resolve("$hash.meta").delete()
    }

    fun clear() {
        storeDir.listFiles()?.forEach { it.delete() }
    }

    private fun writeAtomic(file: File, data: ByteArray) {
        val parent = file.parentFile ?: storeDir
        parent.mkdirs()
        val temp = File.createTempFile(file.name, ".tmp", parent)
        try {
            temp.writeBytes(data)
            try {
                Files.move(
                    temp.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    temp.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
        } catch (e: IOException) {
            throw e
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    private fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(Locale.US, it) }
    }
}

class DiskIndexSegment(
    private val file: File,
    val size: Long
) : Closeable {
    private var raf: RandomAccessFile? = null
    private var channel: FileChannel? = null
    private var closed = false

    @Volatile
    private var mappedBuffer: MappedByteBuffer? = null

    private fun ensureChannelLocked(): FileChannel {
        check(!closed) { "DiskIndexSegment is closed" }
        channel?.let { return it }
        val openedRaf = RandomAccessFile(file, "r")
        val openedChannel = openedRaf.channel
        raf = openedRaf
        channel = openedChannel
        return openedChannel
    }

    fun readBlock(offset: Long, length: Int): ByteArray {
        require(offset >= 0L) { "offset must be non-negative" }
        require(length >= 0) { "length must be non-negative" }
        if (length == 0) return ByteArray(0)

        val buf = ByteArray(length)
        val totalRead = synchronized(this) {
            val ch = ensureChannelLocked()
            val wrapper = ByteBuffer.wrap(buf)
            var position = offset
            var readSoFar = 0
            while (readSoFar < length) {
                val n = ch.read(wrapper, position)
                if (n <= 0) break
                readSoFar += n
                position += n
            }
            readSoFar
        }
        return if (totalRead == length) buf else buf.copyOf(totalRead)
    }

    fun map(): MappedByteBuffer {
        mappedBuffer?.let { buffer ->
            if (!closed) return buffer
        }
        return synchronized(this) {
            check(!closed) { "DiskIndexSegment is closed" }
            mappedBuffer ?: ensureChannelLocked().map(
                FileChannel.MapMode.READ_ONLY,
                0,
                size
            ).also { mappedBuffer = it }
        }
    }

    override fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
            mappedBuffer = null
            runCatching { channel?.close() }
            runCatching { raf?.close() }
            channel = null
            raf = null
        }
    }
}
