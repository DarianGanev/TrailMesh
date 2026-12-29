package org.trailmesh.app.persistence

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.crypto.tink.subtle.Ed25519Sign
import java.security.SecureRandom
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.trailmesh.app.exchange.*
import org.trailmesh.app.maps.reportEndpoint
import org.trailmesh.app.maps.importFeed
import org.trailmesh.app.relevance.*
import org.trailmesh.app.security.ReportSigner

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ReportPriorityTest {
    private val now = 1_800_000_000_000L
    private val area = RelevanceContext(manualArea = Area(GeoPoint(0, 0), 5000))
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val signer = object : ReportSigner {
        private val seed = ByteArray(32).also { SecureRandom().nextBytes(it) }
        override val publicKey = Ed25519Sign.KeyPair.newKeyPairFromSeed(seed).publicKey
        override fun sign(message: ByteArray) = Ed25519Sign(seed).sign(message)
    }

    private suspend fun save(db: ReportRepository, category: String, status: String, lat: Long = 0): String {
        val draft = ReportDraft(category, status, now, lat, 0, 1, "", now + 7_200_000, 12)
        return (db.author(draft, signer, now) as StoreOutcome.Stored).id
    }

    @Test fun onlyHttpsOriginsCanBeReportServers() {
        assertEquals("https://example.org/v1/reports", reportEndpoint("https://example.org/").toString())
        for (invalid in listOf("http://example.org", "https://user@example.org", "https://example.org/?q=1", "https://example.org/path")) {
            assertTrue(runCatching { reportEndpoint(invalid) }.isFailure)
        }
    }

    @Test fun onlineCopiesAreTerminalAndCannotDrainNearbyGrants() = runBlocking {
        val db = ReportRepository.open(context, UUID.randomUUID().toString())
        val reader = ReportRepository.open(context, UUID.randomUUID().toString())
        val id = save(db, "trail", "icy")
        val wire = db.loadForExchange(id, now)!!.wire
        val line = java.util.Base64.getEncoder().encodeToString(wire)
        val result = importFeed(reader, listOf(line, line, "!!!")) { now }
        assertEquals("New reports saved: 1. Rejected: 1.", result)
        assertTrue(id in reader.currentIDs(listOf(id), now))
        assertNull(reader.loadForExchange(id, now))
        assertEquals(StoreOutcome.Duplicate(id), db.ingestOnline(wire) { now })
        assertEquals(12, db.loadForExchange(id, now)!!.descriptor.hops)
        assertTrue(reader.ingestOnline(byteArrayOf(1)) { now } is StoreOutcome.Rejected)
        reader.close()
        db.close()
    }

    @Test fun splitSurvivesRestartAndLostConfirmation() = runBlocking {
        val file = UUID.randomUUID().toString()
        val source = ReportRepository.open(context, file)
        val id = save(source, "weather", "storm")
        val offer = source.loadSelectedForExchange(id, now, area)!!
        assertEquals(4, offer.descriptor.hops)
        source.close()
        val reopened = ReportRepository.open(context, file)
        val reader = ReportRepository.open(context, UUID.randomUUID().toString())
        assertEquals(StoreOutcome.Stored(id), reader.ingestTransferred(offer.wire, 3) { now })
        assertEquals(3, reopened.loadSelectedForExchange(id, now, area)!!.descriptor.hops)
        assertEquals(3, reader.loadSelectedForExchange(id, now, area)!!.descriptor.hops)
        assertEquals(StoreOutcome.Duplicate(id), reader.ingestTransferred(offer.wire, 3) { now })
        for (hops in listOf(2, 1, 1)) {
            val next = reader.loadSelectedForExchange(id, now, area)!!
            assertEquals(hops, next.descriptor.hops)
            assertArrayEquals(offer.wire, next.wire)
        }
        reader.close()
        reopened.close()
    }

    @Test fun proximityOnlyBreaksTiesWhenEnabled() = runBlocking {
        val db = ReportRepository.open(context, UUID.randomUUID().toString())
        val far = save(db, "water", "dry", 300000)
        val near = save(db, "water", "dry")
        val warning = save(db, "trail", "blocked", 300000)
        val plain = db.selectedInventoryPage(null, 8, now, area).priority
        val ranked = db.selectedInventoryPage(null, 8, now, area.copy(prioritizeNear = true)).priority
        assertEquals(plain[near], plain[far])
        assertTrue(ranked.getValue(near).score > ranked.getValue(far).score)
        assertTrue(ranked.getValue(warning).warning)
        db.close()
    }

    @Test fun oneWarningCanJumpAheadAcrossPages() {
        val order = OfferOrder()
        val items = listOf("ordinary", "storm", "ice").map { ReportDescriptor(it, 100, 2) }
        val ranks = mapOf(
            "ordinary" to OfferRank(2_800_000),
            "storm" to OfferRank(100_000, warning = true),
            "ice" to OfferRank(90_000, warning = true),
        )
        val older = ranks + ("ordinary" to OfferRank(2_800_001))
        assertEquals(items, order.order(items, older))
        assertEquals(listOf(items[1], items[0], items[2]), order.order(items, ranks))
        assertEquals(items, order.order(items, ranks))
    }

    @Test fun reserveAdmitsWarningAtCapacity() = runBlocking {
        val db = ReportRepository.open(context, UUID.randomUUID().toString())
        val reader = ReportRepository.open(context, UUID.randomUUID().toString())
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            reader.database.openHelper.writableDatabase.execSQL(
                "WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM seq WHERE n<9999) INSERT INTO seen_ids SELECT printf('%064x',n), ?, 'stored' FROM seq", arrayOf(now + 100000))
        }
        val water = save(db, "water", "dry")
        val storm = save(db, "weather", "storm")
        val ordinary = db.loadSelectedForExchange(water, now, area)!!
        val warning = db.loadSelectedForExchange(storm, now, area)!!
        assertEquals(StoreOutcome.Rejected("quota"), reader.ingestTransferred(ordinary.wire, 3) { now })
        assertEquals(StoreOutcome.Stored(storm), reader.ingestTransferred(warning.wire, 3) { now })
        reader.close()
        db.close()
    }

    @Test fun grantCanOnlyDecrease() = runBlocking {
        val db = ReportRepository.open(context, UUID.randomUUID().toString())
        val local = "01".repeat(16)
        val peer = "02".repeat(16)
        val item = ReportDescriptor("ab".repeat(32), 100, 2)
        for (hops in listOf(1, 3)) {
            val session = ExchangeSession(SelectedRepositoryExchangeStore(db, area), local, 1) { now }
            session.start(0)
            session.receive(1, ExchangeWire.encode(ExchangeFrame(peer, ExchangeWire.ZERO, ExchangeMessage.Hello(257))), 1)
            val summary = ExchangeMessage.Summary(0, false, listOf(item))
            session.receive(1, ExchangeWire.encode(ExchangeFrame(peer, local, summary)), 2)
            val offer = ExchangeMessage.Offer(1, item.copy(hops = hops))
            val replies = session.receive(1, ExchangeWire.encode(ExchangeFrame(peer, local, offer)), 3)
            if (hops == 1) assertTrue(replies.isEmpty())
            else assertEquals(ExchangeMessage.Close(3), ExchangeWire.decode(replies.single().bytes).message)
        }
        db.close()
    }

    @Test fun priorityRequiresNegotiation() = runBlocking {
        val db = ReportRepository.open(context, UUID.randomUUID().toString())
        val first = save(db, "water", "dry")
        val second = save(db, "weather", "storm")
        val ids = listOf(first, second).sorted()
        val base = SelectedRepositoryExchangeStore(db, area)
        val store = object : ReportExchangeStore by base {
            override suspend fun inventoryPage(afterID: String?, limit: Int, now: Long) =
                base.inventoryPage(afterID, limit, now).copy(priority = mapOf(ids.last() to OfferRank(10)))
        }
        val local = "01".repeat(16)
        val peer = "02".repeat(16)
        for (features in listOf(1L, 257L)) {
            val session = ExchangeSession(store, local, 1) { now }
            session.start(0)
            session.receive(1, ExchangeWire.encode(ExchangeFrame(peer, ExchangeWire.ZERO, ExchangeMessage.Hello(features))), 1)
            val replies = session.receive(1, ExchangeWire.encode(ExchangeFrame(peer, local, ExchangeMessage.Request(ids))), 2)
            val offer = ExchangeWire.decode(replies.first().bytes).message as ExchangeMessage.Offer
            assertEquals(if (features == 1L) ids.first() else ids.last(), offer.report.id)
        }
        db.close()
    }
}
