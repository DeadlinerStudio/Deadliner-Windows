package com.deadliner.windows.core

/**
 * Both clients append path components to a service base URL and persist that base.
 * A query/fragment would swallow the appended path, and userinfo would persist a secret.
 * Reject ambiguous separators and controls before handing the input to different URL parsers.
 * Encoded path characters and an @ inside a directory name are safe here.
 */
internal fun String.unsafeServiceBase(): Boolean {
    if (any { it == '?' || it == '#' || it == '\\' || it.isISOControl() }) return true
    // A disabled, partially typed URL can have a missing slash after the scheme.
    val authority = replaceFirst(SCHEME, "").trimStart('/').substringBefore('/')
    return '@' in authority
}

private val SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
