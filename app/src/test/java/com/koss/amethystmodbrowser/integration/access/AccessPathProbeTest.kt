package com.koss.amethystmodbrowser.integration.access

import org.junit.Assert.assertEquals
import org.junit.Test

class AccessPathProbeTest {
    @Test
    fun missingPathIsNotFound() {
        assertEquals(
            PathAccessStatus.NOT_FOUND,
            AccessPathProbe.classify(
                exists = false,
                isDirectory = false,
                canRead = false,
                listingSucceeded = false,
                writeTestPassed = null
            )
        )
    }

    @Test
    fun fileIsNotDirectory() {
        assertEquals(
            PathAccessStatus.NOT_DIRECTORY,
            AccessPathProbe.classify(
                exists = true,
                isDirectory = false,
                canRead = true,
                listingSucceeded = false,
                writeTestPassed = null
            )
        )
    }

    @Test
    fun unreadableDirectoryIsRejected() {
        assertEquals(
            PathAccessStatus.NOT_READABLE,
            AccessPathProbe.classify(
                exists = true,
                isDirectory = true,
                canRead = false,
                listingSucceeded = false,
                writeTestPassed = null
            )
        )
    }

    @Test
    fun directoryCanBeReadableButReadOnly() {
        assertEquals(
            PathAccessStatus.READABLE,
            AccessPathProbe.classify(
                exists = true,
                isDirectory = true,
                canRead = true,
                listingSucceeded = true,
                writeTestPassed = false
            )
        )
    }

    @Test
    fun successfulTemporaryWriteProducesReadWriteStatus() {
        assertEquals(
            PathAccessStatus.READ_WRITE,
            AccessPathProbe.classify(
                exists = true,
                isDirectory = true,
                canRead = true,
                listingSucceeded = true,
                writeTestPassed = true
            )
        )
    }

    @Test
    fun writeIsNotAssumedWithoutAnActiveWriteTest() {
        assertEquals(
            PathAccessStatus.READABLE,
            AccessPathProbe.classify(
                exists = true,
                isDirectory = true,
                canRead = true,
                listingSucceeded = true,
                writeTestPassed = null
            )
        )
    }
}
