package com.transfer.flash.server.master

import com.transfer.flash.server.storage.ServerDatabase
import com.transfer.flash.server.testing.PostgresTestDatabase

/** A fresh `flash_master` for one test: a schema of the test server, without the hub's own tables. */
internal fun freshMasterDatabase(): ServerDatabase =
    ServerDatabase(PostgresTestDatabase.freshUrl(), PostgresTestDatabase.USER, PostgresTestDatabase.PASSWORD, maxPoolSize = 4, legacySchema = false)
