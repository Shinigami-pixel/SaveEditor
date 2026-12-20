package com.saveeditor.app

import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.system.exitProcess

/** Started by Shizuku as the shell user. Needs a public no-arg constructor. */
class FileService : IFileService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun list(path: String): Array<String> {
        val files = File(path).listFiles() ?: return emptyArray()
        return files
            .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            .map { if (it.isDirectory) "d|${it.name}" else "f|${it.length()}|${it.name}" }
            .toTypedArray()
    }

    override fun open(path: String, mode: Int): ParcelFileDescriptor? {
        return try {
            val flags = if (mode == 0) {
                ParcelFileDescriptor.MODE_READ_ONLY
            } else {
                ParcelFileDescriptor.MODE_WRITE_ONLY or
                    ParcelFileDescriptor.MODE_CREATE or
                    ParcelFileDescriptor.MODE_TRUNCATE
            }
            ParcelFileDescriptor.open(File(path), flags)
        } catch (e: Exception) {
            null
        }
    }

    override fun copy(src: String, dst: String): Boolean {
        return try {
            FileInputStream(src).use { input ->
                FileOutputStream(dst).use { output -> input.copyTo(output) }
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    override fun exists(path: String): Boolean = File(path).exists()
}
