package com.nuvio.app.features.tvremote

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

/** Just enough protobuf for the Android TV Remote protocol (varints and length-delimited fields). */
internal class ProtoWriter {
    private val out = ByteArrayOutputStream()

    private fun varint(value: Long) {
        var v = value
        while (true) {
            if (v and 0x7FL.inv() == 0L) { out.write(v.toInt()); return }
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
    }

    fun int(field: Int, value: Long): ProtoWriter { varint((field shl 3).toLong()); varint(value); return this }
    fun int(field: Int, value: Int) = int(field, value.toLong())
    fun bytes(field: Int, value: ByteArray): ProtoWriter {
        varint(((field shl 3) or 2).toLong()); varint(value.size.toLong()); out.write(value); return this
    }
    fun string(field: Int, value: String) = bytes(field, value.encodeToByteArray())
    fun message(field: Int, build: ProtoWriter.() -> Unit) = bytes(field, ProtoWriter().apply(build).toByteArray())
    fun toByteArray(): ByteArray = out.toByteArray()

    companion object {
        /** Writes [payload] with its varint length in front, as both remote channels expect. */
        fun writeFramed(stream: OutputStream, payload: ByteArray) {
            val len = ByteArrayOutputStream()
            var v = payload.size.toLong()
            while (true) {
                if (v and 0x7FL.inv() == 0L) { len.write(v.toInt()); break }
                len.write(((v and 0x7F) or 0x80).toInt()); v = v ushr 7
            }
            stream.write(len.toByteArray() + payload)
            stream.flush()
        }

        fun readFramed(stream: InputStream): ByteArray {
            var shift = 0
            var length = 0L
            while (true) {
                val b = stream.read()
                if (b < 0) throw EOFException("TV closed the connection")
                length = length or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) break
                shift += 7
                if (shift > 35) throw IllegalStateException("Bad message length")
            }
            if (length > 1_000_000) throw IllegalStateException("Message too large")
            val buf = ByteArray(length.toInt())
            var read = 0
            while (read < buf.size) {
                val n = stream.read(buf, read, buf.size - read)
                if (n < 0) throw EOFException("TV closed the connection")
                read += n
            }
            return buf
        }
    }
}

/** Fields of one protobuf message: varints as Long, length-delimited as ByteArray. */
internal class ProtoMessage(bytes: ByteArray) {
    val fields: Map<Int, List<Any>>

    init {
        val map = HashMap<Int, MutableList<Any>>()
        var i = 0
        fun varint(): Long {
            var shift = 0
            var result = 0L
            while (true) {
                val b = bytes[i++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
        }
        while (i < bytes.size) {
            val key = varint()
            val field = (key ushr 3).toInt()
            when ((key and 7).toInt()) {
                0 -> map.getOrPut(field) { mutableListOf() }.add(varint())
                2 -> {
                    val len = varint().toInt()
                    map.getOrPut(field) { mutableListOf() }.add(bytes.copyOfRange(i, i + len))
                    i += len
                }
                1 -> i += 8
                5 -> i += 4
                else -> break
            }
        }
        fields = map
    }

    fun has(field: Int) = fields.containsKey(field)
    fun long(field: Int): Long? = fields[field]?.firstOrNull() as? Long
    fun message(field: Int): ProtoMessage? = (fields[field]?.firstOrNull() as? ByteArray)?.let(::ProtoMessage)
}
