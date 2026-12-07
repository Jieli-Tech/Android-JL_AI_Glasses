package com.jieli.ai.glasses.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [StorageRootPolicy] 的判定表
 *
 * 所有用例都构造 [StorageRootFacts]，不碰 Android API。
 */
class StorageRootPolicyTest {

    private fun facts(
        persisted: StorageRootMode = StorageRootMode.UNKNOWN,
        userUnlocked: Boolean = true,
        volumeReady: Boolean = true,
        externalRootReady: Boolean = false,
        externalAppDirPresent: Boolean = false,
    ) = StorageRootFacts(
        persisted = persisted,
        userUnlocked = userUnlocked,
        volumeReady = volumeReady,
        externalRootReady = externalRootReady,
        externalAppDirPresent = externalAppDirPresent,
    )

    @Test
    fun `persisted internal stays internal even if external is ready`() {
        val result = StorageRootPolicy.decide(
            facts(persisted = StorageRootMode.INTERNAL, externalRootReady = true)
        )
        assertEquals(StorageRootKind.INTERNAL, result.kind)
        assertNull(result.persistMode)
    }

    @Test
    fun `persisted internal stays internal when nothing is available`() {
        val result = StorageRootPolicy.decide(
            facts(
                persisted = StorageRootMode.INTERNAL,
                userUnlocked = false,
                volumeReady = false,
            )
        )
        assertEquals(StorageRootKind.INTERNAL, result.kind)
        assertNull(result.persistMode)
    }

    @Test
    fun `first successful external use is persisted once`() {
        val first = StorageRootPolicy.decide(facts(externalRootReady = true))
        assertEquals(StorageRootKind.EXTERNAL, first.kind)
        assertEquals(StorageRootMode.EXTERNAL, first.persistMode)

        val again = StorageRootPolicy.decide(
            facts(persisted = StorageRootMode.EXTERNAL, externalRootReady = true)
        )
        assertEquals(StorageRootKind.EXTERNAL, again.kind)
        assertNull(again.persistMode)
    }

    @Test
    fun `external used before but unavailable now does not fall back`() {
        val result = StorageRootPolicy.decide(
            facts(persisted = StorageRootMode.EXTERNAL, externalRootReady = false)
        )
        assertEquals(StorageRootKind.UNAVAILABLE, result.kind)
        assertNull(result.persistMode)
    }

    @Test
    fun `external dir present is treated as old data and blocks fallback`() {
        val result = StorageRootPolicy.decide(
            facts(externalRootReady = false, externalAppDirPresent = true)
        )
        assertEquals(StorageRootKind.UNAVAILABLE, result.kind)
        assertEquals(StorageRootMode.EXTERNAL, result.persistMode)
    }

    @Test
    fun `locked user is a temporary state and is not persisted`() {
        val result = StorageRootPolicy.decide(
            facts(externalRootReady = false, userUnlocked = false)
        )
        assertEquals(StorageRootKind.UNAVAILABLE, result.kind)
        assertNull(result.persistMode)
    }

    @Test
    fun `volume not ready is a temporary state and is not persisted`() {
        val result = StorageRootPolicy.decide(
            facts(externalRootReady = false, volumeReady = false)
        )
        assertEquals(StorageRootKind.UNAVAILABLE, result.kind)
        assertNull(result.persistMode)
    }

    @Test
    fun `mounted and unlocked but app dir uncreatable falls back to internal`() {
        val result = StorageRootPolicy.decide(facts(externalRootReady = false))
        assertEquals(StorageRootKind.INTERNAL, result.kind)
        assertEquals(StorageRootMode.INTERNAL, result.persistMode)
        assertEquals("mounted-but-app-dir-uncreatable", result.reason)
    }
}
