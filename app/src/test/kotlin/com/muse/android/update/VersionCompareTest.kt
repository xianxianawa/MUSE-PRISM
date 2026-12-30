package com.muse.android.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionCompareTest {

    @Test
    fun newerPatchIsDetected() {
        assertTrue(compareVersions("0.2.1", "0.2.0") > 0)
        assertTrue(compareVersions("v0.2.1", "v0.2.0") > 0)
        assertTrue(compareVersions("0.3.0", "0.2.9") > 0)
        assertTrue(compareVersions("1.0.0", "0.99.99") > 0)
    }

    @Test
    fun numericPartsAreComparedAsNumbers() {
        assertTrue(compareVersions("0.10.0", "0.9.9") > 0)
        assertTrue(compareVersions("10.0.0", "9.0.0") > 0)
    }

    @Test
    fun sameVersionIsEqual() {
        assertEquals(0, compareVersions("0.2.0", "0.2.0"))
        assertEquals(0, compareVersions("v0.2.0", "0.2.0"))
        assertEquals(0, compareVersions("1.0", "1.0.0"))
    }

    @Test
    fun olderVersionIsOlder() {
        assertTrue(compareVersions("0.1.3", "0.2.0") < 0)
        assertTrue(compareVersions("v0.1.3", "v0.2.0") < 0)
    }

    @Test
    fun prereleaseAndBuildSuffixAreIgnored() {
        assertEquals(0, compareVersions("0.2.1-rc1", "0.2.1"))
        assertEquals(0, compareVersions("0.2.1+build5", "0.2.1"))
    }
}
