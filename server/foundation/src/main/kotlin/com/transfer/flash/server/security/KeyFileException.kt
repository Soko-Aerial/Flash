package com.transfer.flash.server.security

/**
 * A key file that cannot be trusted: unreadable, corrupt, mismatching, or unexpectedly present/absent.
 *
 * The hub FAILS CLOSED on this (SEC-04): it never regenerates a key because a file looked wrong, since a silently
 * replaced key invalidates every pin and every certificate it ever signed.
 */
class KeyFileException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)
