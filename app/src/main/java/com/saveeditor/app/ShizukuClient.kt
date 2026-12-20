package com.saveeditor.app

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import rikka.shizuku.Shizuku

/** Shared connection to the Shizuku file service. Call everything here from the main thread. */
object ShizukuClient {

    const val ROOT_PATH = "/storage/emulated/0"
    const val START_PATH = "/storage/emulated/0/Android/data"
    const val REQUEST_CODE = 1001

    private val main = Handler(Looper.getMainLooper())
    private val waiting = ArrayList<(IFileService) -> Unit>()
    private var binding = false
    private var service: IFileService? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            main.post {
                binding = false
                if (binder.pingBinder()) {
                    val svc = IFileService.Stub.asInterface(binder)
                    service = svc
                    val callbacks = waiting.toList()
                    waiting.clear()
                    callbacks.forEach { it(svc) }
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            main.post {
                service = null
                binding = false
            }
        }
    }

    fun hasPermission(): Boolean =
        Shizuku.pingBinder() &&
            !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED

    private fun serviceArgs(context: Context): Shizuku.UserServiceArgs =
        Shizuku.UserServiceArgs(ComponentName(context.packageName, FileService::class.java.name))
            .daemon(false)
            .processNameSuffix("files")
            .version(1)

    /** Runs [onReady] as soon as the file service is connected, or [onError] with the reason. */
    fun whenReady(context: Context, onReady: (IFileService) -> Unit, onError: (String) -> Unit) {
        val existing = service
        if (existing != null && existing.asBinder().pingBinder()) {
            onReady(existing)
            return
        }
        if (!Shizuku.pingBinder()) {
            onError("Shizuku is not running")
            return
        }
        if (!hasPermission()) {
            onError("Shizuku permission not granted")
            return
        }
        waiting.add(onReady)
        if (!binding) {
            binding = true
            try {
                Shizuku.bindUserService(serviceArgs(context), connection)
            } catch (e: Throwable) {
                binding = false
                waiting.clear()
                onError(e.message ?: e.javaClass.simpleName)
            }
        }
    }
}

fun humanSize(n: Long): String = when {
    n < 1024L -> "$n B"
    n < 1024L * 1024L -> "${n / 1024L} KB"
    else -> "${n / (1024L * 1024L)} MB"
}
