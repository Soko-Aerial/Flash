package com.transfer.flash.server.mail

import com.transfer.flash.server.tenancy.MailTemplateId

/** One rendered email: a short plain-text part and a simple HTML part that says the same (§10.6.2). */
data class RenderedMail(val subject: String, val text: String, val html: String)

/**
 * The §10.6.2 templates, read once from the `mail/<id>.txt` and `mail/<id>.html` resources. A `.txt` file is a `Subject:` line,
 * a blank line and the body. `{name}` is a parameter. Every template names exactly the parameters its [MailTemplateId] lists,
 * checked when the templates load, so a typo in a file stops the master at start rather than sending a broken email.
 *
 * Parameters lose every control character (a subject never gains a header line), and the HTML part escapes them.
 */
class MailTemplates private constructor(private val sources: Map<MailTemplateId, Source>) {

    private class Source(val subject: String, val text: String, val html: String)

    /** Renders [template] with [params]. Throws [IllegalArgumentException] when a parameter is missing or not the template's. */
    fun render(template: MailTemplateId, params: Map<String, String>): RenderedMail {
        val missing = template.params - params.keys
        require(missing.isEmpty()) { "the ${template.id} email needs ${missing.sorted().joinToString()}" }
        val extra = params.keys - template.params
        require(extra.isEmpty()) { "the ${template.id} email has no ${extra.sorted().joinToString()}" }
        val clean = params.mapValues { (_, v) -> cleanParam(v) }
        val source = sources.getValue(template)
        return RenderedMail(
            subject = fill(source.subject, clean),
            text = fill(source.text, clean),
            html = fill(source.html, clean.mapValues { (_, v) -> escapeHtml(v) }),
        )
    }

    companion object {
        private val PARAM = Regex("""\{([a-z_]+)}""")

        /** Loads every template from the classpath; throws [IllegalStateException] naming the first file that is wrong. */
        fun load(): MailTemplates = MailTemplates(
            MailTemplateId.entries.associateWith { id ->
                val text = resource("${id.id}.txt")
                val html = resource("${id.id}.html")
                check(text.startsWith("Subject: ")) { "mail/${id.id}.txt must start with a Subject: line" }
                val subject = text.substringBefore('\n').removePrefix("Subject: ").trim()
                val body = text.substringAfter('\n').removePrefix("\n").trimEnd()
                check(subject.isNotEmpty() && body.isNotEmpty()) { "mail/${id.id}.txt has an empty subject or body" }
                val inText = names(subject) + names(body)
                check(inText == id.params) { "mail/${id.id}.txt names ${inText.sorted()} but ${id.id} takes ${id.params.sorted()}" }
                // The HTML part says what the body says (the subject is a header, not part of it).
                check(names(html) == names(body)) { "mail/${id.id}.html names ${names(html).sorted()} but its text body names ${names(body).sorted()}" }
                Source(subject, body, html)
            },
        )

        private fun names(part: String): Set<String> = PARAM.findAll(part).map { it.groupValues[1] }.toSet()

        private fun resource(name: String): String =
            MailTemplates::class.java.getResourceAsStream("/mail/$name")?.use { String(it.readBytes(), Charsets.UTF_8) }
                ?: throw IllegalStateException("mail/$name is missing")

        private fun fill(template: String, params: Map<String, String>): String =
            PARAM.replace(template) { m -> params.getValue(m.groupValues[1]) }

        private fun cleanParam(value: String): String =
            buildString(value.length) {
                for (c in value) append(if (Character.isISOControl(c) || Character.getType(c) == Character.FORMAT.toInt()) ' ' else c)
            }.trim()

        private fun escapeHtml(value: String): String =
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
}
