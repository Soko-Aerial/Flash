package com.transfer.flash.server.master

/**
 * The steps of creating an organisation, in order (MASTER-MULTITENANT-PLAN §7.5). `master_orgs.provisioning_step` holds the
 * last one completed, so Retry continues after it. Each step checks what already exists before it acts, so repeating one
 * after a crash is safe.
 */
enum class ProvisioningStep {
    ROW, DIR, ROLE_DB, ROOT, HUB_KEY, DELEGATION, RUNTIME, ADMIN, ACTIVE;

    val next: ProvisioningStep? get() = entries.getOrNull(ordinal + 1)
}
