package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException
import java.time.Instant
import java.time.ZoneId

class AccountCheckTest {

    private val utc = ZoneId.of("UTC")
    private val now = Instant.parse("2026-12-09T00:00:00Z").toEpochMilli()

    // ------------------------------------------------------- Real-Debrid

    @Test fun realDebridPremiumShowsUserAndDaysLeft() {
        val h = AccountCheck.parseRealDebrid(
            """{"id":1,"username":"matt","type":"premium","premium":8640000,"expiration":"2027-03-19T00:00:00.000Z"}""",
            now, utc,
        )
        assertEquals(Health.State.Ok, h.state)
        assertEquals("matt · Premium · 100 days remaining", h.summary)
    }

    @Test fun realDebridEndingSoonWarns() {
        val h = AccountCheck.parseRealDebrid(
            """{"username":"matt","type":"premium","expiration":"2026-12-12T00:00:00.000Z"}""", now, utc,
        )
        assertEquals(Health.State.Warn, h.state)
        assertEquals("matt · Premium · 3 days remaining", h.summary)
    }

    @Test fun realDebridExpiredIsBad() {
        val h = AccountCheck.parseRealDebrid(
            """{"username":"matt","type":"premium","expiration":"2026-11-01T00:00:00.000Z"}""", now, utc,
        )
        assertEquals(Health.State.Bad, h.state)
        assertEquals("matt · Premium expired 1 Nov 2026", h.summary)
    }

    @Test fun realDebridFreeAccountWarns() {
        val h = AccountCheck.parseRealDebrid("""{"username":"matt","type":"free"}""", now, utc)
        assertEquals(Health.State.Warn, h.state)
        assertEquals("matt · Free account", h.summary)
    }

    // ------------------------------------------------------------ TorBox

    @Test fun torBoxProPlan() {
        val h = AccountCheck.parseTorBox(
            """{"success":true,"detail":"ok","data":{"email":"m@x.com","plan":2,"premium_expires_at":"2027-01-08T00:00:00Z"}}""",
            now, utc,
        )
        assertEquals(Health.State.Ok, h.state)
        assertEquals("m@x.com · Pro · 30 days remaining", h.summary)
    }

    @Test fun torBoxOffsetTimestampParses() {
        val h = AccountCheck.parseTorBox(
            """{"success":true,"data":{"email":"m@x.com","plan":1,"premium_expires_at":"2027-01-08T00:00:00+00:00"}}""",
            now, utc,
        )
        assertEquals("m@x.com · Essential · 30 days remaining", h.summary)
    }

    @Test fun torBoxFreePlanWarns() {
        val h = AccountCheck.parseTorBox("""{"success":true,"data":{"email":"m@x.com","plan":0}}""", now, utc)
        assertEquals(Health.State.Warn, h.state)
        assertEquals("m@x.com · Free plan", h.summary)
    }

    @Test fun torBoxFailureUsesDetail() {
        val h = AccountCheck.parseTorBox("""{"success":false,"detail":"Invalid API key"}""", now, utc)
        assertEquals(Health.State.Bad, h.state)
        assertEquals("Invalid API key", h.summary)
    }

    // --------------------------------------------------------- Premiumize

    @Test fun premiumizeInvalidKeyIsBadNotWarn() {
        val withMsg = AccountCheck.parsePremiumize("""{"status":"error","message":"Not logged in."}""", now, utc)
        assertEquals(Health.State.Bad, withMsg.state)
        assertEquals("Not logged in.", withMsg.summary)

        val bare = AccountCheck.parsePremiumize("""{"status":"error"}""", now, utc)
        assertEquals(Health.State.Bad, bare.state)
        assertEquals("Invalid key", bare.summary)
    }

    @Test fun premiumizeActiveEndingSoonAndExpiredMatchOtherDebrid() {
        val activeUntil = Instant.parse("2027-01-08T00:00:00Z").epochSecond
        val active = AccountCheck.parsePremiumize("""{"status":"success","premium_until":$activeUntil}""", now, utc)
        assertEquals(Health.State.Ok, active.state)
        assertEquals("Premium · 30 days remaining", active.summary)

        val soonUntil = Instant.parse("2026-12-12T00:00:00Z").epochSecond
        val soon = AccountCheck.parsePremiumize("""{"status":"success","premium_until":$soonUntil}""", now, utc)
        assertEquals(Health.State.Warn, soon.state)
        assertFalse(soon.isTransientFailure)

        val expiredUntil = Instant.parse("2026-11-01T00:00:00Z").epochSecond
        val expired = AccountCheck.parsePremiumize("""{"status":"success","premium_until":$expiredUntil}""", now, utc)
        assertEquals(Health.State.Bad, expired.state)
    }

    // ------------------------------------------------------------- Trakt

    @Test fun traktVipUser() {
        val h = AccountCheck.parseTraktSettings("""{"user":{"username":"matt","vip":true}}""")
        assertEquals(Health.ok("matt · VIP"), h)
    }

    @Test fun traktPlainUser() {
        assertEquals(Health.ok("sam"), AccountCheck.parseTraktSettings("""{"user":{"username":"sam","vip":false}}"""))
    }

    // ------------------------------------------------------------ Xtream

    @Test fun xtreamActiveWithExpiryAndConnections() {
        val exp = Instant.parse("2027-06-01T00:00:00Z").epochSecond
        val h = AccountCheck.parseXtream(
            """{"user_info":{"auth":1,"status":"Active","exp_date":"$exp","max_connections":"2","active_cons":"1"}}""",
            now, utc,
        )
        assertEquals(Health.State.Ok, h.state)
        assertEquals("Active · 1 of 2 streams in use · until 1 Jun 2027", h.summary)
    }

    @Test fun xtreamNullExpiryMeansNoEnd() {
        val h = AccountCheck.parseXtream(
            """{"user_info":{"auth":1,"status":"Active","exp_date":null,"max_connections":"1","active_cons":"0"}}""",
            now, utc,
        )
        assertEquals(Health.ok("Active · 0 of 1 streams in use"), h)
    }

    @Test fun xtreamExpiredIsBad() {
        val exp = Instant.parse("2026-10-01T00:00:00Z").epochSecond
        val h = AccountCheck.parseXtream("""{"user_info":{"auth":1,"status":"Active","exp_date":"$exp"}}""", now, utc)
        assertEquals(Health.bad("Expired on 1 Oct 2026"), h)
    }

    @Test fun xtreamRejectedLogin() {
        assertEquals(Health.bad("Invalid credentials"), AccountCheck.parseXtream("""{"user_info":{"auth":0}}""", now, utc))
    }

    @Test fun xtreamDisabledAccountIsBad() {
        val h = AccountCheck.parseXtream("""{"user_info":{"auth":1,"status":"Disabled"}}""", now, utc)
        assertEquals(Health.State.Bad, h.state)
    }

    @Test fun nonXtreamAnswer() {
        assertEquals(Health.bad("Not a valid Xtream panel"), AccountCheck.parseXtream("""{"hello":1}""", now, utc))
    }

    // ------------------------------------------------- the smaller checks

    @Test fun tvdbToken() {
        assertEquals(Health.State.Ok, AccountCheck.parseTvdbLogin("""{"status":"success","data":{"token":"abc"}}""").state)
        assertEquals(Health.State.Bad, AccountCheck.parseTvdbLogin("""{"status":"failure","data":null}""").state)
    }

    @Test fun prowlarrVersion() {
        assertEquals(Health.ok("Prowlarr 1.28.2"), AccountCheck.parseProwlarr("""{"appName":"Prowlarr","version":"1.28.2"}"""))
        assertEquals(Health.State.Bad, AccountCheck.parseProwlarr("""{"foo":1}""").state)
    }

    @Test fun modelsSortedAndDeduped() {
        val ids = AccountCheck.parseModels("""{"data":[{"id":"b"},{"id":"a"},{"id":"b"},{"id":""}]}""")
        assertEquals(listOf("a", "b"), ids)
        assertEquals(emptyList<String>(), AccountCheck.parseModels("""{"object":"list"}"""))
    }

    @Test fun manifestName() {
        assertEquals("Torrentio", AccountCheck.parseManifestName("""{"id":"x","name":"Torrentio"}"""))
        assertNull(AccountCheck.parseManifestName("""{"id":"x"}"""))
    }

    @Test fun failuresAreClassified() {
        assertEquals(Health.bad("Invalid key"), AccountCheck.failure(IOException("HTTP 401 nope")))
        assertEquals(Health.bad("Invalid key"), AccountCheck.failure(IOException("HTTP 403 nope")))
        assertEquals(Health.bad("Address not found"), AccountCheck.failure(IOException("HTTP 404 x")))
        val serverErr = AccountCheck.failure(IOException("HTTP 502 bad gateway"))
        assertEquals(Health.warn("Server error 502"), serverErr)
        assertTrue(serverErr.isTransientFailure)
        val offline = AccountCheck.failure(java.net.UnknownHostException("x"))
        assertEquals(Health.State.Warn, offline.state)
        assertTrue(offline.isTransientFailure)
        assertEquals(Health.bad("Session expired - pair again"), AccountCheck.failure(TraktExpiredException(), "Session expired - pair again"))
        assertEquals(Health.bad("Session expired - pair again"), AccountCheck.failure(SimklExpiredException(), "Session expired - pair again"))
    }

    @Test fun rejectedOnlyForAuthFailures() {
        assertTrue(AccountCheck.isRejected(RuntimeException("HTTP 401 Unauthorized")))
        assertTrue(AccountCheck.isRejected(RuntimeException("HTTP 403")))
        assertFalse(AccountCheck.isRejected(RuntimeException("HTTP 500")))
        assertFalse(AccountCheck.isRejected(java.net.SocketTimeoutException("timeout")))
    }

    @Test fun instantFormats() {
        assertEquals(Instant.parse("2027-01-08T00:00:00Z"), AccountCheck.parseInstant("2027-01-08T00:00:00Z"))
        assertEquals(Instant.parse("2027-01-08T00:00:00Z"), AccountCheck.parseInstant("2027-01-08T00:00:00.000Z"))
        assertEquals(Instant.parse("2027-01-08T00:00:00Z"), AccountCheck.parseInstant("2027-01-08 00:00:00"))
        assertNull(AccountCheck.parseInstant("null"))
        assertNull(AccountCheck.parseInstant(""))
    }
}
