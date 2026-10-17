package top.maimaioo.cnbapp.android.data.local

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import top.maimaioo.cnbapp.android.data.model.HomeMutationResult
import top.maimaioo.cnbapp.android.data.model.HomeRemoteState
import top.maimaioo.cnbapp.android.data.model.Repo

class HomeSyncPreferencesTest {
    private class Storage : HomePreferencesStorage {
        var value: String? = null
        var fail = false
        override fun read() = value
        override fun write(value: String) { check(!fail); this.value = value }
    }
    private val a = Repo(path = "team/a", visibilityLevel = "Secret")
    private val b = Repo(path = "team/b")
    private fun state(paths: List<String> = emptyList(), revision: Long = 1, layout: String = "cards",
        removed: Map<String, Long> = emptyMap(), initialized: Boolean = true) =
        HomeRemoteState(initialized, 1, revision, if (initialized) 1000 else null, layout, paths, removed)

    @Test fun legacyMigrationKeepsCloudOrderLayoutAndTombstones() {
        val storage = Storage().apply { value = Json.encodeToString(HomePreferencesSnapshot(
            layout = HomeLayout.CARDS, accounts = mapOf("a" to listOf(a, b, Repo(path = "team/removed")))) ) }
        val prefs = HomePreferences(storage)
        prefs.acceptRemote("a", state(listOf("team/cloud"), layout = "compact", removed = mapOf("team/removed" to 1)), 100)
        assertEquals(listOf("team/cloud", a.path, b.path), prefs.state.value.accounts["a"]!!.map { it.path })
        assertEquals(HomeLayout.COMPACT, prefs.layoutFor("a"))
        assertEquals("Secret", prefs.state.value.accounts["a"]!![1].visibilityLevel)
        val frozen = prefs.freezeMutation("a")!!
        assertEquals(listOf(a.path, b.path), frozen.request.operations.mapNotNull { it.path })
        assertFalse(frozen.request.operations.any { it.type == "set_layout" })
        assertEquals(listOf(a, b, Repo(path = "team/removed")), prefs.syncFor("a").originalProjects)
    }

    @Test fun initializedEmptyNeverImportsTombstonedProjectOrLocalLayout() {
        val prefs = HomePreferences(Storage())
        prefs.setPinned("a", a, true)
        prefs.setLayout(HomeLayout.COMPACT)
        prefs.acceptRemote("a", state(removed = mapOf(a.path to 1)), 100)
        assertTrue(prefs.state.value.accounts["a"].isNullOrEmpty())
        assertEquals(HomeLayout.CARDS, prefs.layoutFor("a"))
        assertNull(prefs.freezeMutation("a"))
    }

    @Test fun newCloudAndEmptyLocalStillInitializeOnce() {
        val storage = Storage()
        val prefs = HomePreferences(storage)
        prefs.acceptRemote("a", state(revision = 0, initialized = false), 100)
        val frozen = prefs.freezeMutation("a")!!
        prefs.acknowledge("a", frozen, HomeMutationResult(1, state()), 101)
        val restored = HomePreferences(storage)
        restored.acceptRemote("a", state(), 102)
        assertTrue(restored.syncFor("a").migrated)
        assertNull(restored.freezeMutation("a"))
    }

    @Test fun frozenBatchSurvivesRestartAndDoesNotAbsorbLaterEdits() {
        val storage = Storage()
        val prefs = HomePreferences(storage)
        prefs.acceptRemote("a", state(), 100)
        prefs.setPinned("a", a, true)
        val frozen = prefs.freezeMutation("a")!!
        prefs.setPinned("a", b, true)
        val restored = HomePreferences(storage)
        assertEquals(frozen, restored.freezeMutation("a"))
        // 服务已处理 pin 后又收到别的设备的修改，重试返回原 applied_revision 与最新 state。
        restored.acknowledge("a", frozen, HomeMutationResult(2, state(listOf(a.path, "team/cloud"), 3)), 101)
        assertEquals(listOf(a.path, "team/cloud", b.path), restored.state.value.accounts["a"]!!.map { it.path })
        assertEquals(listOf(b.path), restored.freezeMutation("a")!!.request.operations.mapNotNull { it.path })
    }

    @Test fun offlineOldPinAndSortCannotReviveRemoteUnpin() {
        val prefs = HomePreferences(Storage())
        prefs.acceptRemote("a", state(listOf(b.path)), 100)
        prefs.setPinned("a", a, true)
        prefs.reorder("a", listOf(a.path, b.path))
        val frozen = prefs.freezeMutation("a")!!
        val removed = state(listOf(b.path), 3, removed = mapOf(a.path to 3))
        assertEquals(1, prefs.rejectMutation("a", frozen, removed))
        assertEquals(listOf(b.path), prefs.state.value.accounts["a"]!!.map { it.path })
        val next = prefs.freezeMutation("a")!!
        assertFalse(next.request.operations.any { it.type == "pin" })
        prefs.acknowledge("a", next, HomeMutationResult(3, removed), 101)
        prefs.setPinned("a", a, true)
        assertEquals(3L, prefs.freezeMutation("a")!!.request.operations.first().expectedRemovalRevision)
    }

    @Test fun undoInFlightUnpinWaitsForOriginalAppliedRevision() {
        val prefs = HomePreferences(Storage())
        prefs.acceptRemote("a", state(listOf(a.path, b.path)), 100)
        prefs.setPinned("a", a, false)
        val frozen = prefs.freezeMutation("a")!!
        prefs.setPinned("a", a, true, position = 0)
        // 新的远端解除为 3；不能把撤销前提自动提升成 3。
        prefs.acknowledge("a", frozen, HomeMutationResult(2, state(listOf(b.path), 3, removed = mapOf(a.path to 3))), 101)
        val undo = prefs.freezeMutation("a")!!
        assertEquals(2L, undo.request.operations.first().expectedRemovalRevision)
        assertEquals(1, prefs.rejectMutation("a", undo, state(listOf(b.path), 3, removed = mapOf(a.path to 3)), listOf(a.path)))
        assertEquals(listOf(b.path), prefs.state.value.accounts["a"]!!.map { it.path })
    }

    @Test fun unsentUndoCompactsWithoutInventingRemovalRevision() {
        val prefs = HomePreferences(Storage())
        prefs.acceptRemote("a", state(listOf(a.path)), 100)
        prefs.setPinned("a", a, false)
        prefs.setPinned("a", a, true, 0)
        val mutation = prefs.freezeMutation("a")!!.request
        assertEquals(listOf("pin", "reorder"), mutation.operations.map { it.type })
        assertEquals(0L, mutation.operations.first().expectedRemovalRevision)
    }

    @Test fun layoutsAndQueuesAreIsolatedPerAccount() {
        val prefs = HomePreferences(Storage())
        prefs.acceptRemote("a", state(listOf(a.path)), 100)
        prefs.acceptRemote("b", state(listOf(b.path)), 100)
        prefs.setLayout("a", HomeLayout.COMPACT)
        assertEquals(HomeLayout.CARDS, prefs.layoutFor("b"))
        assertEquals(HomeLayout.COMPACT, prefs.layoutFor("a"))
        assertNull(prefs.freezeMutation("b"))
        assertEquals(listOf(b.path), prefs.state.value.accounts["b"]!!.map { it.path })
    }

    @Test fun failedAtomicWriteDoesNotPublishPinQueueOrLayout() {
        val storage = Storage()
        val prefs = HomePreferences(storage)
        prefs.acceptRemote("a", state(), 100)
        val before = prefs.state.value
        storage.fail = true
        assertThrows(IllegalStateException::class.java) { prefs.setPinned("a", a, true) }
        assertThrows(IllegalStateException::class.java) { prefs.setLayout("a", HomeLayout.COMPACT) }
        assertEquals(before, prefs.state.value)
        assertEquals(before, HomePreferences(storage).state.value)
    }

    @Test fun migrationOverLimitRetainsOriginalAndCloudCanBeRetriedAfterAdjustment() {
        val prefs = HomePreferences(Storage())
        prefs.setPinned("a", a, true)
        val cloud = (1..100).map { "cloud/p$it" }
        val before = prefs.state.value
        assertThrows(IllegalArgumentException::class.java) { prefs.acceptRemote("a", state(cloud), 100) }
        assertEquals(before, prefs.state.value)
        prefs.setPinned("a", a, false)
        prefs.acceptRemote("a", state(cloud), 101)
        assertEquals(cloud, prefs.state.value.accounts["a"]!!.map { it.path })
    }

    @Test fun alreadyMigratedAccountNeverReimportsItsOriginalBackup() {
        val storage = Storage().apply { value = Json.encodeToString(HomePreferencesSnapshot(accounts = mapOf("a" to listOf(a)))) }
        val prefs = HomePreferences(storage)
        prefs.acceptRemote("a", state(listOf(a.path)), 100)
        prefs.acceptRemote("a", state(revision = 2, removed = mapOf(a.path to 2)), 101)
        val restored = HomePreferences(storage)
        restored.acceptRemote("a", state(revision = 2, removed = mapOf(a.path to 2)), 102)
        assertTrue(restored.state.value.accounts["a"].isNullOrEmpty())
        assertNull(restored.freezeMutation("a"))
    }

    @Test fun damagedStorageCannotBeOverwrittenByNewLocalOperations() {
        val storage = Storage().apply { value = "damaged" }
        val prefs = HomePreferences(storage)
        assertThrows(IllegalStateException::class.java) { prefs.setPinned("a", a, true) }
        assertEquals("damaged", storage.value)
        assertTrue(prefs.state.value.accounts.isEmpty())
    }

    @Test fun lowerRevisionIsRejectedWithoutChangingLocalOrConfirmedState() {
        val prefs = HomePreferences(Storage())
        prefs.acceptRemote("a", state(listOf(a.path), 5), 100)
        val before = prefs.state.value
        assertThrows(IllegalArgumentException::class.java) { prefs.acceptRemote("a", state(revision = 4), 101) }
        assertEquals(before, prefs.state.value)
    }

    @Test fun longUnicodeOperationsAreSplitBelowRequestByteLimit() {
        val prefs = HomePreferences(Storage())
        prefs.acceptRemote("a", state(), 100)
        val segment = "项".repeat(160)
        repeat(100) { prefs.setPinned("a", Repo(path = "team/$segment$it"), true) }
        prefs.reorder("a", prefs.state.value.accounts["a"]!!.map { it.path }.reversed())
        val frozen = prefs.freezeMutation("a")!!
        val json = Json { encodeDefaults = true; explicitNulls = false }
        assertTrue(json.encodeToString(frozen.request).toByteArray(Charsets.UTF_8).size <= 65_536)
        assertTrue(frozen.changeIds.size < prefs.syncFor("a").pending.size)
    }

    @Test fun concurrentCloudInitializationKeepsCloudLayoutAndAddsBothDevicesProjects() {
        val prefs = HomePreferences(Storage())
        prefs.setLayout(HomeLayout.COMPACT)
        prefs.setPinned("a", a, true)
        prefs.acceptRemote("a", state(revision = 0, initialized = false), 100)
        val frozen = prefs.freezeMutation("a")!!
        val otherDevice = state(listOf(b.path), 1, "cards")
        prefs.rejectMutation("a", frozen, otherDevice)
        assertEquals(HomeLayout.CARDS, prefs.layoutFor("a"))
        assertEquals(listOf(b.path, a.path), prefs.state.value.accounts["a"]!!.map { it.path })
        assertFalse(prefs.freezeMutation("a")!!.request.operations.any { it.type == "set_layout" })
    }
}
