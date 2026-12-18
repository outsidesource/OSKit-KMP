@file:OptIn(ExperimentalWasmJsInterop::class)

package com.outsidesource.oskitkmp.filesystem

import com.outsidesource.oskitkmp.concurrency.kmpAwaitOutcome
import com.outsidesource.oskitkmp.io.IKmpIoSink
import com.outsidesource.oskitkmp.io.IKmpIoSource
import com.outsidesource.oskitkmp.io.WasmDownloadableKmpIoSink
import com.outsidesource.oskitkmp.io.WasmFileStreamKmpIoSink
import com.outsidesource.oskitkmp.io.WasmKmpIoSource
import com.outsidesource.oskitkmp.lib.toByteArray
import com.outsidesource.oskitkmp.outcome.Outcome
import com.outsidesource.oskitkmp.outcome.unwrapOrReturn
import org.w3c.files.File
import kotlin.js.unsafeCast

actual suspend fun KmpFsRef.source(): Outcome<IKmpIoSource, KmpFsError> {
    if (isDirectory) return Outcome.Error(KmpFsError.ReadWriteOnDirectory)
    // External refs from the <input> fallback hold a plain File, which is readable without the File System API
    if (fsType == KmpFsType.Internal && !supportsOpfs) return Outcome.Error(KmpFsError.NotSupported)

    val file = getFile().unwrapOrReturn { return it }
    return Outcome.Ok(WasmKmpIoSource(file.unsafeCast()))
}

actual suspend fun KmpFsRef.sink(mode: KmpFsWriteMode): Outcome<IKmpIoSink, KmpFsError> {
    if (isDirectory) return Outcome.Error(KmpFsError.ReadWriteOnDirectory)
    if (fsType == KmpFsType.Internal && !supportsOpfs) return Outcome.Error(KmpFsError.NotSupported)
    // Without the File System Access API (e.g. non-secure origins) external files can't be written in place
    if (fsType == KmpFsType.External && !supportsFileSystemApi) return downloadableSink(mode)

    val handle = WasmFsHandleRegister.getHandle(ref, WasmFsHandleAccessMode.Write)
        as? FileSystemFileHandle ?: return Outcome.Error(KmpFsError.InvalidRef)
    val writable = handle.createWritable(createWritableOptions(mode == KmpFsWriteMode.Append)).kmpAwaitOutcome()
        .unwrapOrReturn { return Outcome.Error(KmpFsError.Unknown(it.error)) }

    if (mode == KmpFsWriteMode.Append) {
        val file = handle.getFile().kmpAwaitOutcome()
            .unwrapOrReturn { return Outcome.Error(KmpFsError.Unknown(it.error)) }
        writable.seek(file.size).kmpAwaitOutcome()
            .unwrapOrReturn { return Outcome.Error(KmpFsError.Unknown(it.error)) }
    }

    return Outcome.Ok(WasmFileStreamKmpIoSink(writable))
}

private suspend fun KmpFsRef.downloadableSink(mode: KmpFsWriteMode): Outcome<IKmpIoSink, KmpFsError> {
    val handle = WasmFsHandleRegister.getHandle(ref)
    if (handle is WasmPendingDownload) return Outcome.Ok(WasmDownloadableKmpIoSink(name))

    if (handle !is File) return Outcome.Error(KmpFsError.InvalidRef)
    if (mode != KmpFsWriteMode.Append) return Outcome.Ok(WasmDownloadableKmpIoSink(name))

    val existingBytes = handle.unsafeCast<Blob>().arrayBuffer().kmpAwaitOutcome()
        .unwrapOrReturn { return Outcome.Error(KmpFsError.Unknown(it.error)) }
        .toByteArray()

    return Outcome.Ok(WasmDownloadableKmpIoSink(name, existingBytes))
}

private suspend fun KmpFsRef.getFile(): Outcome<File, KmpFsError> {
    val file = if (supportsFileSystemApi) {
        val handle = WasmFsHandleRegister.getHandle(ref)
            as? FileSystemFileHandle ?: return Outcome.Error(KmpFsError.InvalidRef)
        handle.getFile().kmpAwaitOutcome().unwrapOrReturn { return Outcome.Error(KmpFsError.Unknown(it.error)) }
    } else {
        WasmFsHandleRegister.getHandle(ref) as? File ?: return Outcome.Error(KmpFsError.InvalidRef)
    }

    return Outcome.Ok(file)
}

internal actual suspend fun onKmpFileRefPersisted(ref: KmpFsRef) {
    val handle = WasmFsHandleRegister.getHandle(ref.ref) ?: return
    if (handle !is FileSystemHandle) return
    WasmFsHandleRegister.persistHandle(ref.ref, handle)
}

internal actual suspend fun internalClearPersistedDataCache(ref: KmpFsRef?) {
    WasmFsHandleRegister.removePersistedHandle(ref?.ref)
}
