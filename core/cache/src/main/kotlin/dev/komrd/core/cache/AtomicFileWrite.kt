package dev.komrd.core.cache

import java.io.File
import java.io.IOException

/** 読込中の利用者や中断で壊れたファイルを見せないよう、別名で書き切ってから差し替える。 */
internal inline fun replaceAtomically(
    file: File,
    write: (temp: File) -> Unit,
) {
    file.parentFile?.mkdirs()
    val temp = File.createTempFile("write", ".tmp", file.parentFile)
    try {
        write(temp)
        if (!temp.renameTo(file)) throw IOException("Failed to replace ${file.absolutePath}")
    } finally {
        temp.delete()
    }
}
