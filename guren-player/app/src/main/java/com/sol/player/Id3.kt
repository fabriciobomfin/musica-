package com.sol.player

import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * ID3v2.4 escrito manualmente (sem dependencias).
 * Frames de texto em UTF-8 (encoding 3), tamanhos synchsafe,
 * APIC com capa JPEG.
 */
object Id3 {

    fun buildTag(
        title: String,
        artist: String,
        album: String,
        genre: String,
        year: String,
        coverJpeg: ByteArray?
    ): ByteArray {
        val frames = ByteArrayOutputStream()
        frames.write(textFrame("TIT2", title))
        frames.write(textFrame("TPE1", artist))
        frames.write(textFrame("TALB", album))
        if (genre.isNotBlank()) frames.write(textFrame("TCON", genre))
        if (year.isNotBlank()) {
            frames.write(textFrame("TDRC", year))
            frames.write(textFrame("TYER", year))
        }
        if (coverJpeg != null && coverJpeg.isNotEmpty()) {
            frames.write(apicFrame(coverJpeg))
        }
        val body = frames.toByteArray()
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte()))
        out.write(4) // versao 2.4
        out.write(0)
        out.write(0) // flags
        out.write(synchsafe(body.size))
        out.write(body)
        return out.toByteArray()
    }

    fun writeTag(
        out: OutputStream,
        title: String,
        artist: String,
        album: String,
        genre: String,
        year: String,
        coverJpeg: ByteArray?
    ) {
        out.write(buildTag(title, artist, album, genre, year, coverJpeg))
    }

    private fun textFrame(id: String, value: String): ByteArray {
        val payload = ByteArrayOutputStream()
        payload.write(3) // UTF-8
        payload.write(value.toByteArray(Charsets.UTF_8))
        return frame(id, payload.toByteArray())
    }

    private fun apicFrame(jpeg: ByteArray): ByteArray {
        val payload = ByteArrayOutputStream()
        payload.write(0) // encoding ISO-8859-1 para mime/descricao
        payload.write("image/jpeg".toByteArray(Charsets.ISO_8859_1))
        payload.write(0)
        payload.write(3) // picture type: capa frontal
        payload.write(0) // descricao vazia
        payload.write(jpeg)
        return frame("APIC", payload.toByteArray())
    }

    private fun frame(id: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(id.toByteArray(Charsets.ISO_8859_1))
        out.write(synchsafe(payload.size))
        out.write(0); out.write(0) // flags
        out.write(payload)
        return out.toByteArray()
    }

    /** Inteiro synchsafe de 28 bits (7 bits por byte), como pede o ID3v2.4. */
    fun synchsafe(value: Int): ByteArray {
        return byteArrayOf(
            ((value shr 21) and 0x7F).toByte(),
            ((value shr 14) and 0x7F).toByte(),
            ((value shr 7) and 0x7F).toByte(),
            (value and 0x7F).toByte()
        )
    }
}
