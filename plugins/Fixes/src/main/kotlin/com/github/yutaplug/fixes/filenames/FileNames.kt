package com.github.yutaplug.fixes.filenames

internal object FileNames {
    /** What Discord knows a spoiler by (`MessageAttachment.SPOILER_PREFIX`). */
    private const val SPOILER = "SPOILER_"

    /** The name of a file Discord calls [fileName], from its [title], which has no extension. */
    fun original(fileName: String, title: String): String {
        val name = title.trim()
        if (name.isEmpty()) return fileName
        val dot = fileName.lastIndexOf('.')
        val extension = if (dot >= 0) fileName.substring(dot) else ""
        val start = if (fileName.startsWith(SPOILER) && !name.startsWith(SPOILER)) SPOILER else ""
        // Apps can send any title, also one that has the extension.
        val end = if (name.endsWith(extension, ignoreCase = true)) "" else extension
        return start + name + end
    }

    /** What to upload a file called [name] as: only control characters, like line breaks, become _. */
    fun toSend(name: String): String {
        val sent = StringBuilder(name)
        var at = 0
        while (at < sent.length) {
            if (Character.isISOControl(sent[at])) sent.setCharAt(at, '_')
            at++
        }
        return sent.toString()
    }
}
