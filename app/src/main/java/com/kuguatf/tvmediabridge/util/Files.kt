package com.kuguatf.tvmediabridge.util

import java.io.File

/** 写文件。海信 TV 文件系统对 rename/tmp 兼容性差，直接写目标文件。 */
fun writeAtomically(target: File, bytes: ByteArray) {
    target.parentFile?.mkdirs()
    target.outputStream().use { it.write(bytes) }
}
