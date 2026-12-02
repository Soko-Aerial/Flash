package com.transfer.flash.core.engine

/**
 * Consumer-facing configuration knobs for engine factories ([Flash.create] on Android,
 * [FlashDesktop.create] on Desktop JVM).
 *
 * Every field has a sensible default, allowing zero-configuration engine assembly.
 */
public data class FlashConfig(
    /**
     * Friendly name advertised to peers. When null, the persisted device identity's name is used
     * (falling back to a platform default on first run).
     *
     * On Desktop this is an in-memory override for what this run advertises. It is never written to
     * the persisted device identity, so it cannot overwrite a name the owner chose in Settings;
     * renaming through the engine persists the new name and ends the override.
     */
    public val displayName: String? = null,

    /**
     * When true, outbound/inbound chunk progress is persisted in Room (`RoomTransferStore`) on both
     * Android and Desktop (ADR-362) so a transfer interrupted by a process restart resumes instead
     * of restarting (falling back to in-session only if the persistent database is unavailable).
     * When false, the transfer repository runs with no persistent store (still fully functional
     * in-session).
     */
    public val enableResume: Boolean = true,

    /**
     * Inbound-offer gate. When false (default), every inbound file arrives as an OFFER that the
     * consumer must accept via [com.transfer.flash.core.transfer.FlashTransferRepository.acceptIncoming];
     * senders park until then. When true, inbound transfers are accepted automatically and senders
     * stream immediately.
     *
     * Applies to paired (trusted) peers only (AGENTS.md section 19). An offer from an unpaired peer
     * always waits for the user.
     */
    public val autoAcceptIncoming: Boolean = false,

    /**
     * Absolute filesystem path for received files. When null, a platform-specific default is used.
     */
    public val receivedFilesPath: String? = null,

    /**
     * Host-defined automatic trust (opt-in). When null (default) peers are trusted only by pairing,
     * exactly as before. When set, a peer whose handshake-proven key the policy approves is trusted
     * without a pairing code, and loses that trust when the policy stops approving it. See
     * [FlashTrustPolicy] for the rules the engine always keeps.
     */
    public val trustPolicy: FlashTrustPolicy? = null,

    /**
     * Host-defined messages over peer sessions ([FlashEngine.appData], opt-in). When false (default)
     * the engine neither offers nor advertises them, and inbound ones are ignored as before.
     */
    public val enableAppData: Boolean = false,

    /**
     * Keeps this engine's identity (device id, identity key, pins, trust, chat database, settings) apart
     * from other namespaces in the same app, e.g. one per signed-in user. Null (default) uses the
     * original storage names, unchanged. A non-null value must not be blank; the same value always
     * maps to the same storage. Only one engine per namespace may be open at a time. Received files
     * are not namespaced: they go where [receivedFilesDir] / [receivedFilesPath] say.
     *
     * Remove a namespace's storage with `Flash.deleteIdentity` (Android) or
     * `FlashDesktop.deleteIdentity` (desktop) after its engine is closed.
     */
    public val identityNamespace: String? = null,
)
