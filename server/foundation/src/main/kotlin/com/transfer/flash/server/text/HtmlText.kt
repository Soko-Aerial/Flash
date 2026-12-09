package com.transfer.flash.server.text

/** Text placed into HTML the server writes itself (the mail templates, the front door's `/console` page). */
object HtmlText {
    /** Escapes `& < > " '`, so [value] is safe both as element text and inside a quoted attribute. */
    fun escape(value: String): String =
        buildString(value.length + 16) {
            for (c in value) {
                when (c) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&#39;")
                    else -> append(c)
                }
            }
        }
}
