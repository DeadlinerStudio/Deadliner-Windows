package com.deadliner.windows.platform

import java.util.Locale

private val reservedNames = setOf("CON", "PRN", "AUX", "NUL") + (1..9).map { "COM$it" } + (1..9).map { "LPT$it" }

/**
 * Windows 文件名的清理（汇总 C11；gaps §3.3）：`\ / : * ? " < > |` 和 U+0000～U+001F 换成 `-`
 * （与 Mac 替换 `/`、`:` 用同一个字符）；去掉末尾的点和空格；整名正好是保留名（CON、PRN、AUX、NUL、COM1～COM9、
 * LPT1～LPT9，不分大小写）时加后缀 `_`。传入不含扩展名的部分，调用方最后再拼 `.png`。
 */
fun safeFileName(name: String): String {
    val replaced = buildString(name.length) {
        for (c in name) append(if (c < ' ' || c in "\\/:*?\"<>|") '-' else c)
    }
    val trimmed = replaced.trimEnd('.', ' ')
    return if (trimmed.uppercase(Locale.ROOT) in reservedNames) trimmed + "_" else trimmed
}
