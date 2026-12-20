package com.saveeditor.app

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import rikka.shizuku.Shizuku

class MainActivity : Activity() {

    private class Entry(val name: String, val isDir: Boolean, val size: Long)

    private lateinit var statusText: TextView
    private lateinit var grantButton: Button
    private lateinit var upButton: Button
    private lateinit var pathText: TextView
    private lateinit var filterEdit: EditText
    private lateinit var emptyText: TextView
    private lateinit var listView: ListView

    private var currentPath = ShizukuClient.START_PATH
    private var entries: List<Entry> = emptyList()
    private var shown: List<Entry> = emptyList()
    private var loadSeq = 0

    private val permissionListener =
        Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { refresh() } }
    private val binderReceivedListener =
        Shizuku.OnBinderReceivedListener { runOnUiThread { refresh() } }
    private val binderDeadListener =
        Shizuku.OnBinderDeadListener { runOnUiThread { refresh() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        grantButton = findViewById(R.id.grantButton)
        upButton = findViewById(R.id.upButton)
        pathText = findViewById(R.id.pathText)
        filterEdit = findViewById(R.id.filterEdit)
        emptyText = findViewById(R.id.emptyText)
        listView = findViewById(R.id.listView)

        grantButton.setOnClickListener { requestAccess() }
        upButton.setOnClickListener { goUp() }
        filterEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                applyFilter()
            }
        })
        listView.setOnItemClickListener { _, _, position, _ -> onEntryClick(position) }

        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionListener)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        super.onDestroy()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (currentPath.length > ShizukuClient.ROOT_PATH.length) goUp() else super.onBackPressed()
    }

    private fun isShizukuInstalled(): Boolean = try {
        packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    private fun showStatus(message: String, showGrant: Boolean) {
        statusText.text = message
        grantButton.visibility = if (showGrant) View.VISIBLE else View.GONE
    }

    private fun refresh() {
        when {
            !Shizuku.pingBinder() -> {
                val msg = if (isShizukuInstalled()) {
                    "Shizuku is installed but not running. Start it in the Shizuku app, then come back."
                } else {
                    "Shizuku is not installed. Install it and start it first."
                }
                showStatus(msg, false)
                clearList()
            }
            Shizuku.isPreV11() -> {
                showStatus("Your Shizuku version is too old. Update it.", false)
                clearList()
            }
            !ShizukuClient.hasPermission() -> {
                showStatus("This app needs Shizuku permission.", true)
                clearList()
            }
            else -> {
                showStatus("Shizuku connected", false)
                load(currentPath)
            }
        }
    }

    private fun requestAccess() {
        if (!Shizuku.pingBinder()) {
            refresh()
            return
        }
        if (Shizuku.shouldShowRequestPermissionRationale()) {
            showStatus(
                "Permission was denied. Open the Shizuku app, find the authorized apps list and allow Save Editor.",
                true
            )
            return
        }
        Shizuku.requestPermission(ShizukuClient.REQUEST_CODE)
    }

    private fun clearList() {
        entries = emptyList()
        shown = emptyList()
        listView.adapter = null
        emptyText.visibility = View.GONE
    }

    private fun load(path: String) {
        currentPath = path
        pathText.text = path.removePrefix(ShizukuClient.ROOT_PATH).ifEmpty { "/" }
        loadSeq += 1
        val seq = loadSeq
        ShizukuClient.whenReady(this, { svc ->
            Thread {
                val parsed = try {
                    svc.list(path).mapNotNull { parse(it) }
                } catch (e: Exception) {
                    emptyList()
                }
                runOnUiThread {
                    if (seq == loadSeq) {
                        entries = parsed
                        applyFilter()
                    }
                }
            }.start()
        }, { msg -> showStatus(msg, false) })
    }

    private fun parse(line: String): Entry? {
        if (line.startsWith("d|")) {
            return Entry(line.substring(2), true, 0L)
        }
        if (line.startsWith("f|")) {
            val parts = line.split("|", limit = 3)
            if (parts.size == 3) {
                return Entry(parts[2], false, parts[1].toLongOrNull() ?: 0L)
            }
        }
        return null
    }

    private fun applyFilter() {
        val f = filterEdit.text.toString().trim()
        shown = if (f.isEmpty()) entries else entries.filter { it.name.contains(f, ignoreCase = true) }
        val labels = shown.map {
            if (it.isDir) "[dir]  ${it.name}" else "${it.name}   (${humanSize(it.size)})"
        }
        listView.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        emptyText.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun onEntryClick(position: Int) {
        val e = shown.getOrNull(position) ?: return
        val p = currentPath.trimEnd('/') + "/" + e.name
        if (e.isDir) {
            filterEdit.setText("")
            load(p)
        } else {
            val intent = Intent(this, EditorActivity::class.java)
            intent.putExtra("path", p)
            intent.putExtra("size", e.size)
            startActivity(intent)
        }
    }

    private fun goUp() {
        if (currentPath.length <= ShizukuClient.ROOT_PATH.length) return
        filterEdit.setText("")
        load(currentPath.substringBeforeLast('/'))
    }
}
