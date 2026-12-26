package com.shilapi.xcertplay

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** P145 OTA7 ControlRequest.appSourceInfo. Only the entry created by this projection is removable. */
internal class FlymeSourceCatalog(private val owner: String, icon: Int) {
    private val entry = sourceEntry(owner, icon)
    private var lastSelection: Any? = null
    val offered get() = lastSelection != null
    private var inserted = false

    fun describe(bytes: ByteArray): String {
        val rows = catalog(bytes) ?: return "原厂音源列表格式未识别"
        val included = if (owner in rows) "已列出星匣" else "未列出星匣"
        return "原厂音源共 ${rows.size} 项，$included"
    }

    // Flyme can rebuild its picker on a source switch without restarting the media process.
    fun offer(selection: Any, call: (String, ByteArray) -> ByteArray?): String? {
        if (lastSelection === selection) return null
        lastSelection = selection
        return update(true, call)
    }

    // A restarted media center can rebuild its picker while retaining the Bluetooth owner.
    fun recheck(call: (String, ByteArray) -> ByteArray?): String? =
        if (offered) update(true, call) else null

    fun confirm(selection: Any, call: (String, ByteArray) -> ByteArray?): String? {
        if (selection !== lastSelection) return null
        return update(true, call)
    }

    fun release(call: (String, ByteArray) -> ByteArray?): String? {
        if (!inserted) return null
        return update(false, call)
    }

    private fun update(add: Boolean, call: (String, ByteArray) -> ByteArray?): String {
        fun read() = call("getAppSourceConfig", byteArrayOf(8, 0))
        val failed = if (add) "FLYME_MEDIA_SOURCE_UNAVAILABLE" else "FLYME_MEDIA_SOURCE_RETAINED"
        try {
            val current = read() ?: return failed
            val rows = catalog(current) ?: return if (add) "FLYME_MEDIA_SOURCE_UNSUPPORTED" else failed
            val mine = rows[owner]
            val next = if (add) {
                if (mine != null) return "FLYME_MEDIA_SOURCE_PRESENT"
                current + entry
            } else {
                if (mine == null) return "FLYME_MEDIA_SOURCE_REMOVED"
                if (!current.sliceArray(mine).contentEquals(entry)) return failed
                current.copyOf(mine.first) + current.copyOfRange(mine.last + 1, current.size)
            }
            // The controller replaces the list. Never publish a stale copy over another app's edit.
            if (!current.contentEquals(read())) return if (add) "FLYME_MEDIA_SOURCE_UNCONFIRMED" else failed
            call("setAppSourceConfig", next)
            if (add) inserted = true
            if (!next.contentEquals(read())) return if (add) "FLYME_MEDIA_SOURCE_UNCONFIRMED" else failed
            inserted = add
            return if (add) "FLYME_MEDIA_SOURCE_LISTED" else "FLYME_MEDIA_SOURCE_REMOVED"
        } catch (_: Exception) {
            // Access to the picker is separate from music focus and steering-wheel controls.
            return failed
        }
    }

    private fun catalog(bytes: ByteArray): Map<String, IntRange>? {
        val input = ByteBuffer.wrap(bytes)
        val rows = mutableMapOf<String, IntRange>()
        if (input.remaining() >= 2 && input.get(0).toInt() == 8 && input.get(1).toInt() == 0) input.position(2)
        while (input.hasRemaining()) {
            val start = input.position()
            if (input.varint() != 162) return null // repeated AppSourceInfo, field 20
            val length = input.varint()
            if (length !in 1..input.remaining()) return null
            val end = input.position() + length
            input.limit(end)
            var name: String? = null
            var hasType = false
            while (input.hasRemaining()) {
                when (input.varint()) {
                    10 -> {
                        if (name != null) return null
                        val size = input.varint()
                        if (size !in 1..input.remaining()) return null
                        name = String(bytes, input.position(), size, Charsets.UTF_8)
                        input.position(input.position() + size)
                    }
                    18, 26, 58 -> {
                        val size = input.varint()
                        if (size !in 0..input.remaining()) return null
                        input.position(input.position() + size)
                    }
                    32 -> {
                        if (input.varint() <= 0) return null
                        hasType = true
                    }
                    40, 48, 64 -> if (input.varint() < 0) return null
                    else -> return null
                }
            }
            if (name == null || !hasType || rows.put(name, start until end) != null) return null
            input.limit(bytes.size)
        }
        if ("com.flyme.auto.music" !in rows || "com.flyme.auto.localmusic.bluetooth" !in rows ||
            "com.flyme.auto.localmusic.usb" !in rows) return null
        return rows
    }

    private fun ByteBuffer.varint(): Int {
        var value = 0
        for (shift in 0..28 step 7) {
            if (!hasRemaining()) return -1
            val part = get().toInt() and 255
            if (shift == 28 && part > 7) return -1
            value = value or ((part and 127) shl shift)
            if (part < 128) return value
        }
        return -1
    }

    private fun sourceEntry(pkg: String, icon: Int): ByteArray {
        val row = ByteArrayOutputStream()
        fun text(tag: Int, value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            row.write(tag)
            row.write(length(bytes.size))
            row.write(bytes)
        }
        text(10, pkg)
        if (icon != 0) text(18, "android.resource://$pkg/$icon")
        text(26, "星匣 CarPlay")
        row.write(byteArrayOf(32, 6, 40, 1)) // music, normal priority
        return byteArrayOf(0xa2.toByte(), 1) + length(row.size()) + row.toByteArray()
    }

    private fun length(size: Int) = if (size < 128) byteArrayOf(size.toByte())
        else byteArrayOf((size or 128).toByte(), (size ushr 7).toByte())
}
