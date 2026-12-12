package com.transfer.flash.server.master

import com.transfer.flash.server.tenancy.MailTemplateId
import com.transfer.flash.server.tenancy.MasterHooks

/** One email a test hub queued. */
internal data class Mailed(val orgId: Long, val to: String, val template: MailTemplateId, val params: Map<String, String>)

/**
 * Each organisation's [MasterHooks] for the master's tests: the real [OrgHooks] (so the console-email index is the real one),
 * with the mail recorded in [mailed] instead of queued. [mailOn] false is a master without SMTP.
 */
internal class TestHooks(private val store: MasterStore, private val audit: MasterAudit) {
    var mailOn = true
    val mailed = ArrayList<Mailed>()

    fun hooksFor(orgId: Long): MasterHooks {
        val real = OrgHooks(store, audit, orgId, null)
        return object : MasterHooks by real {
            override val mailEnabled: Boolean get() = mailOn
            override suspend fun queueMail(to: String, template: MailTemplateId, params: Map<String, String>) {
                check(mailOn) { "mail is off" }
                mailed += Mailed(orgId, to, template, params)
            }
        }
    }
}
