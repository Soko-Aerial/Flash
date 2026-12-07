@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.server.e2e

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.enterprise.EnrollmentOutcome
import com.transfer.flash.server.HubServices
import com.transfer.flash.server.directory.DirectoryActor
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DirectoryReconcileHealsNamesTest {

    private val hubs = ArrayList<E2eHub>()
    private val devices = ArrayList<E2eDevice>()

    @AfterTest
    fun cleanUp() {
        devices.forEach { it.shutdown() }
        hubs.forEach { it.close() }
    }

    @Test
    fun reconcileDirectoryHealsDriftedNamesOnceAndIsIdempotentOnSecondRestart() = runBlocking<Unit> {
        val hub = E2eHub().provision().start().also { hubs += it }
        hub.services.directory.createDepartment("eng", "Engineering", emptyList(), DirectoryActor.CONSOLE)

        val devA = E2eDevice("dev-a", hub).also { devices += it }
        assertIs<EnrollmentOutcome.Enrolled>(devA.client.enroll(hub.invite(department = "eng")))
        assertEquals("Test dev-a", hub.services.identities.device("dev-a")!!.name)
        assertEquals("Test dev-a", hub.services.directory.getDepartmentMember("dev-a")!!.displayName)

        // Seed drift in dir_members and an uncleaned legacy name in hub_devices.
        hub.services.database.withTransaction { c ->
            c.prepareStatement("UPDATE hub_devices SET name = ? WHERE device_id = 'dev-a'").use { st ->
                st.setString(1, "  Aurora\u0007  Prime  ")
                st.executeUpdate()
            }
            c.prepareStatement("UPDATE dir_members SET display_name = 'Stale Dir Name' WHERE device_id = 'dev-a'").use { st ->
                st.executeUpdate()
            }
        }

        val logger = LoggerFactory.getLogger(HubServices::class.java) as Logger
        val prevLevel = logger.level
        val appender = ListAppender<ILoggingEvent>().also { it.start() }
        logger.level = Level.INFO
        logger.addAppender(appender)
        try {
            hub.restart()
            val afterFirst = hub.services.directory.getDepartmentMember("dev-a")!!.displayName
            assertEquals("Aurora Prime", afterFirst)
            val versionAfterFirst = hub.services.directory.currentVersion

            val firstLogs = appender.list.map { it.formattedMessage }
            assertTrue(
                firstLogs.any { it.contains("directory.name.healed count=1") },
                "expected directory.name.healed count=1 in $firstLogs",
            )

            // Second restart must heal 0 rows and must not bump directory version.
            appender.list.clear()
            hub.restart()
            assertEquals("Aurora Prime", hub.services.directory.getDepartmentMember("dev-a")!!.displayName)
            assertEquals(versionAfterFirst, hub.services.directory.currentVersion)
            val secondLogs = appender.list.map { it.formattedMessage }
            assertFalse(
                secondLogs.any { it.contains("directory.name.healed") },
                "second reconcile must not heal again: $secondLogs",
            )
        } finally {
            logger.detachAppender(appender)
            logger.level = prevLevel
        }
    }
}
