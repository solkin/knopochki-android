package com.tomclaw.knopochki.theme

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Скин: палитра плюс подпись автора. Ровно то, что лежит в `.tth`. */
class Skin(
    val title: String,
    val author: String,
    val palette: Palette,
)

/**
 * Формат `.tth`, версия 4 — тональная.
 *
 * Заголовок сохранён от TCUILite (магия 0xAF, версия, UTF-строки), тело
 * заменено: вместо 173 плоских цветов — 78 тонов.
 *
 * ```
 * u16  magic   = 0x00AF
 * u16  version = 4
 * utf  title
 * utf  author
 * i32  count   = 78
 * i32[count]   ARGB
 * ```
 *
 * Весь файл — 312 байт тела плюс подпись.
 */
object SkinIo {

    const val MAGIC = 0x00AF
    const val VERSION = 4

    @Throws(IOException::class)
    fun read(input: InputStream): Skin {
        val data = DataInputStream(input.buffered())
        val magic = data.readUnsignedShort()
        if (magic != MAGIC) throw IOException("Not a theme file: magic 0x%04X".format(magic))
        val version = data.readUnsignedShort()
        if (version != VERSION) {
            // v3 (плоские 173 цвета) читать пока не умеем — это отдельный конвертер.
            throw IOException("Unsupported theme version $version, expected $VERSION")
        }
        val title = data.readUTF()
        val author = data.readUTF()
        val count = data.readInt()
        if (count != Palette.SIZE) throw IOException("Expected ${Palette.SIZE} tones, file has $count")
        val tones = IntArray(count)
        for (i in 0 until count) tones[i] = data.readInt()
        return Skin(title, author, Palette(tones))
    }

    @Throws(IOException::class)
    fun write(output: OutputStream, skin: Skin) {
        val data = DataOutputStream(output.buffered())
        data.writeShort(MAGIC)
        data.writeShort(VERSION)
        data.writeUTF(skin.title)
        data.writeUTF(skin.author)
        data.writeInt(Palette.SIZE)
        for (tone in skin.palette.tones) data.writeInt(tone)
        data.flush()
    }
}
