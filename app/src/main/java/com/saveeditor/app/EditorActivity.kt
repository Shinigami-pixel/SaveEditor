package com.saveeditor.app

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.nio.ByteBuffer
import java.nio.ByteOrder

class EditorActivity : Activity() {

    private enum class VType(val label: String, val size: Int) {
        INT32("Int32", 4),
        INT64("Int64", 8),
        FLOAT("Float", 4),
        DOUBLE("Double", 8)
    }

    private class Hit(val index: Int, val label: String)

    private lateinit var path: String
    private var service: IFileService? = null

    private lateinit var fileInfo: TextView
    private lateinit var queryEdit: EditText
    private lateinit var typeSpinner: Spinner
    private lateinit var findButton: Button
    private lateinit var replaceAllButton: Button
    private lateinit var saveButton: Button
    private lateinit var restoreButton: Button
    private lateinit var resultInfo: TextView
    private lateinit var resultList: ListView

    private var loaded = false
    private var isText = true
    private var text = ""
    private var data = ByteArray(0)
    private var fileSize = 0L
    private var dirty = false

    private var hits: List<Hit> = emptyList()
    private var lastQuery = ""
    private var lastType = VType.INT32

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_editor)

        path = intent.getStringExtra("path") ?: run {
            finish()
            return
        }
        val size = intent.getLongExtra("size", 0L)
        title = path.substringAfterLast('/')

        fileInfo = findViewById(R.id.fileInfo)
        queryEdit = findViewById(R.id.queryEdit)
        typeSpinner = findViewById(R.id.typeSpinner)
        findButton = findViewById(R.id.findButton)
        replaceAllButton = findViewById(R.id.replaceAllButton)
        saveButton = findViewById(R.id.saveButton)
        restoreButton = findViewById(R.id.restoreButton)
        resultInfo = findViewById(R.id.resultInfo)
        resultList = findViewById(R.id.resultList)

        val typeAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            VType.values().map { it.label }
        )
        typeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        typeSpinner.adapter = typeAdapter

        setEnabledUi(false)

        if (size > MAX_SIZE) {
            toast("File is too large (limit 16 MB)")
            finish()
            return
        }

        findButton.setOnClickListener { find() }
        queryEdit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                find()
                true
            } else {
                false
            }
        }
        replaceAllButton.setOnClickListener { replaceAll() }
        saveButton.setOnClickListener { save() }
        restoreButton.setOnClickListener { restore() }
        resultList.setOnItemClickListener { _, _, position, _ ->
            hits.getOrNull(position)?.let { editHit(it) }
        }

        fileInfo.text = "Connecting to Shizuku..."
        ShizukuClient.whenReady(this, { svc ->
            service = svc
            load()
        }, { msg ->
            fileInfo.text = "$msg. Go back and check the Shizuku status."
        })
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (dirty) {
            AlertDialog.Builder(this)
                .setTitle("Discard unsaved changes?")
                .setPositiveButton("Discard") { _, _ -> finish() }
                .setNegativeButton("Keep editing", null)
                .show()
        } else {
            super.onBackPressed()
        }
    }

    // ---------------------------------------------------------------- loading

    private fun load() {
        val svc = service ?: return
        fileInfo.text = "Loading..."
        Thread {
            try {
                val pfd = svc.open(path, 0) ?: throw IllegalStateException("cannot open file")
                val bytes = ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
                val head = bytes.copyOf(minOf(bytes.size, 8192))
                val hasNul = head.any { it.toInt() == 0 }
                val decoded = String(bytes, Charsets.UTF_8)
                val textSafe = !hasNul && decoded.toByteArray(Charsets.UTF_8).contentEquals(bytes)
                runOnUiThread {
                    isText = textSafe
                    if (textSafe) {
                        text = decoded
                        data = ByteArray(0)
                    } else {
                        data = bytes
                        text = ""
                    }
                    fileSize = bytes.size.toLong()
                    loaded = true
                    dirty = false
                    clearHits()
                    setEnabledUi(true)
                    typeSpinner.visibility = if (isText) View.GONE else View.VISIBLE
                    queryEdit.hint = if (isText) "Text to find (e.g. 1000)" else "Number to find"
                    updateInfo()
                }
            } catch (e: Exception) {
                runOnUiThread { fileInfo.text = "Cannot read file: ${e.message}" }
            }
        }.start()
    }

    private fun updateInfo() {
        val mode = if (isText) "text" else "binary"
        val flag = if (dirty) " - UNSAVED CHANGES" else ""
        fileInfo.text = path + "\n" + mode + " - " + humanSize(fileSize) + flag
    }

    private fun setEnabledUi(enabled: Boolean) {
        queryEdit.isEnabled = enabled
        typeSpinner.isEnabled = enabled
        findButton.isEnabled = enabled
        replaceAllButton.isEnabled = enabled
        saveButton.isEnabled = enabled
        restoreButton.isEnabled = enabled
    }

    private fun markDirty() {
        dirty = true
        updateInfo()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    // ---------------------------------------------------------------- searching

    private fun find() {
        if (!loaded) return
        val q = queryEdit.text.toString()
        if (q.isEmpty()) return
        if (isText) {
            findText(q)
        } else {
            findBinary(q, VType.values()[typeSpinner.selectedItemPosition])
        }
    }

    private fun findText(q: String) {
        if (q.isEmpty()) return
        lastQuery = q
        val out = ArrayList<Hit>()
        var from = 0
        while (out.size <= MAX_HITS) {
            val i = text.indexOf(q, from)
            if (i < 0) break
            out.add(Hit(i, snippet(i, q.length)))
            from = i + q.length
        }
        val capped = out.size > MAX_HITS
        if (capped) out.removeAt(out.size - 1)
        hits = out
        showHits(capped)
    }

    private fun snippet(i: Int, len: Int): String {
        val a = maxOf(0, i - 24)
        val b = minOf(text.length, i + len + 24)
        val s = text.substring(a, i) + "\u00AB" + text.substring(i, i + len) + "\u00BB" + text.substring(i + len, b)
        return s.replace('\n', ' ').replace('\r', ' ')
    }

    private fun findBinary(q: String, t: VType) {
        val needle = encode(t, q)
        if (needle == null) {
            toast("Not a valid ${t.label} value")
            return
        }
        lastQuery = q
        lastType = t
        val offsets = scan(needle, MAX_HITS + 1)
        val capped = offsets.size > MAX_HITS
        val shownOffsets = if (capped) offsets.subList(0, MAX_HITS) else offsets
        hits = shownOffsets.map {
            Hit(it, "0x" + it.toString(16).uppercase() + "   =   " + decode(t, it))
        }
        showHits(capped)
    }

    private fun scan(needle: ByteArray, limit: Int): List<Int> {
        val out = ArrayList<Int>()
        val n = needle.size
        val last = data.size - n
        val first = needle[0]
        var i = 0
        while (i <= last) {
            if (data[i] == first) {
                var j = 1
                while (j < n && data[i + j] == needle[j]) j++
                if (j == n) {
                    out.add(i)
                    if (out.size >= limit) break
                }
            }
            i++
        }
        return out
    }

    private fun showHits(capped: Boolean) {
        resultList.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, hits.map { it.label })
        resultInfo.text = when {
            hits.isEmpty() -> "No matches"
            capped -> "First ${hits.size} matches shown. Tap one to edit it."
            else -> "${hits.size} match(es). Tap one to edit it."
        }
    }

    private fun clearHits() {
        hits = emptyList()
        resultList.adapter = null
        resultInfo.text = ""
    }

    // ---------------------------------------------------------------- editing

    private fun editHit(h: Hit) {
        if (isText) {
            val old = lastQuery
            prompt("Replace this match with", old) { v ->
                text = text.substring(0, h.index) + v + text.substring(h.index + old.length)
                markDirty()
                findText(old)
            }
        } else {
            val t = lastType
            prompt("New ${t.label} value", decode(t, h.index)) { v ->
                val bytes = encode(t, v)
                if (bytes == null) {
                    toast("Not a valid ${t.label} value")
                } else {
                    System.arraycopy(bytes, 0, data, h.index, bytes.size)
                    markDirty()
                    findBinary(lastQuery, t)
                }
            }
        }
    }

    private fun replaceAll() {
        if (!loaded) return
        val q = queryEdit.text.toString()
        if (q.isEmpty()) {
            toast("Type the value to find first")
            return
        }
        if (isText) {
            var count = 0
            var from = 0
            while (true) {
                val i = text.indexOf(q, from)
                if (i < 0) break
                count++
                from = i + q.length
            }
            if (count == 0) {
                toast("No matches")
                return
            }
            prompt("Replace all $count matches with", q) { v ->
                text = text.replace(q, v)
                markDirty()
                clearHits()
                toast("$count replaced")
            }
        } else {
            val t = VType.values()[typeSpinner.selectedItemPosition]
            val needle = encode(t, q)
            if (needle == null) {
                toast("Not a valid ${t.label} value")
                return
            }
            val offsets = ArrayList<Int>()
            var next = 0
            for (o in scan(needle, Int.MAX_VALUE)) {
                if (o >= next) {
                    offsets.add(o)
                    next = o + needle.size
                }
            }
            if (offsets.isEmpty()) {
                toast("No matches")
                return
            }
            prompt("Set all ${offsets.size} matches to", q) { v ->
                val bytes = encode(t, v)
                if (bytes == null) {
                    toast("Not a valid ${t.label} value")
                } else {
                    for (o in offsets) System.arraycopy(bytes, 0, data, o, bytes.size)
                    markDirty()
                    clearHits()
                    toast("${offsets.size} patched")
                }
            }
        }
    }

    private fun prompt(title: String, initial: String, onOk: (String) -> Unit) {
        val edit = EditText(this)
        edit.setText(initial)
        edit.setSelection(edit.text.length)
        edit.setSingleLine(true)
        val pad = (16 * resources.displayMetrics.density).toInt()
        edit.setPadding(pad, pad, pad, pad)
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(edit)
            .setPositiveButton("OK") { _, _ -> onOk(edit.text.toString()) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------------------------------------------------------------- values

    private fun encode(t: VType, s: String): ByteArray? {
        return try {
            val bb = ByteBuffer.allocate(t.size).order(ByteOrder.LITTLE_ENDIAN)
            val v = s.trim()
            when (t) {
                VType.INT32 -> {
                    val n = v.toLong()
                    require(n >= Int.MIN_VALUE.toLong() && n <= 0xFFFFFFFFL)
                    bb.putInt(n.toInt())
                }
                VType.INT64 -> bb.putLong(v.toLong())
                VType.FLOAT -> bb.putFloat(v.toFloat())
                VType.DOUBLE -> bb.putDouble(v.toDouble())
            }
            bb.array()
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun decode(t: VType, offset: Int): String {
        val bb = ByteBuffer.wrap(data, offset, t.size).order(ByteOrder.LITTLE_ENDIAN)
        return when (t) {
            VType.INT32 -> bb.getInt().toString()
            VType.INT64 -> bb.getLong().toString()
            VType.FLOAT -> bb.getFloat().toString()
            VType.DOUBLE -> bb.getDouble().toString()
        }
    }

    // ---------------------------------------------------------------- saving

    private fun save() {
        val svc = service ?: return
        if (!loaded) return
        val bytes = if (isText) text.toByteArray(Charsets.UTF_8) else data
        setEnabledUi(false)
        Thread {
            var ok = false
            val msg = try {
                val bak = "$path.bak"
                // The first backup is the untouched original, so it is never overwritten.
                if (!svc.exists(bak) && !svc.copy(path, bak)) {
                    throw IllegalStateException("could not create backup")
                }
                val pfd = svc.open(path, 1) ?: throw IllegalStateException("cannot open file for writing")
                ParcelFileDescriptor.AutoCloseOutputStream(pfd).use { it.write(bytes) }
                ok = true
                "Saved. Original kept as " + bak.substringAfterLast('/')
            } catch (e: Exception) {
                "Save failed: ${e.message}"
            }
            runOnUiThread {
                if (ok) {
                    dirty = false
                    fileSize = bytes.size.toLong()
                    updateInfo()
                }
                setEnabledUi(true)
                toast(msg)
            }
        }.start()
    }

    private fun restore() {
        val svc = service ?: return
        AlertDialog.Builder(this)
            .setTitle("Restore original?")
            .setMessage("Overwrites the file with the backup made on the first save.")
            .setPositiveButton("Restore") { _, _ ->
                setEnabledUi(false)
                Thread {
                    val bak = "$path.bak"
                    val ok = try {
                        svc.exists(bak) && svc.copy(bak, path)
                    } catch (e: Exception) {
                        false
                    }
                    runOnUiThread {
                        if (ok) {
                            toast("Restored")
                            load()
                        } else {
                            setEnabledUi(true)
                            toast("No backup found, or restore failed")
                        }
                    }
                }.start()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    companion object {
        private const val MAX_HITS = 500
        private const val MAX_SIZE = 16L * 1024L * 1024L
    }
}
