@file:OptIn(ExperimentalWasmJsInterop::class)

package com.outsidesource.oskitkmp.io

import com.outsidesource.oskitkmp.concurrency.kmpAwait
import com.outsidesource.oskitkmp.concurrency.kmpAwaitOutcome
import com.outsidesource.oskitkmp.filesystem.FileSystemWritableFileStream
import com.outsidesource.oskitkmp.filesystem.downloadFile
import com.outsidesource.oskitkmp.filesystem.writeOptions
import com.outsidesource.oskitkmp.lib.toArrayBuffer
import okio.Buffer

internal class WasmFileStreamKmpIoSink(
    private val writableFileStream: FileSystemWritableFileStream,
) : IKmpIoSink {

    private var isClosed = false

    override suspend fun write(
        source: ByteArray,
        sourceOffset: Int,
        byteCount: Int,
    ): IKmpIoSink {
        check(!isClosed) { "closed" }
        val data = source.toArrayBuffer(startIndex = sourceOffset, byteCount = byteCount)
        val options = writeOptions(type = "write", data = data)
        writableFileStream.write(options).kmpAwait()
        return this
    }

    override suspend fun flush() { /* Noop in WASM */ }

    override suspend fun close() {
        writableFileStream.close().kmpAwaitOutcome()
        isClosed = true
    }
}

/**
 * Buffers all written bytes in memory and delivers them to the user as a download of [fileName] when closed. Used for
 * external files when the File System Access API is unavailable and files can't be written in place.
 */
internal class WasmDownloadableKmpIoSink(
    private val fileName: String,
    initialBytes: ByteArray = ByteArray(0),
) : IKmpIoSink {

    private val buffer = Buffer().write(initialBytes)
    private var isClosed = false

    override suspend fun write(
        source: ByteArray,
        sourceOffset: Int,
        byteCount: Int,
    ): IKmpIoSink {
        check(!isClosed) { "closed" }
        buffer.write(source, sourceOffset, byteCount)
        return this
    }

    override suspend fun flush() { /* The download can only happen once, on close */ }

    override suspend fun close() {
        if (isClosed) return
        isClosed = true
        downloadFile(buffer.readByteArray(), fileName)
    }
}
