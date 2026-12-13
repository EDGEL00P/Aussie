package com.aussie.tv.data

import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.assertEquals
import org.junit.Test

class ErrorTextTest {

    private val calm = "Something went wrong. Try again."

    @Test
    fun humanMessagesPassThrough() {
        listOf(
            "No playlist yet. Add one in Options.",
            "This playlist has no channels.",
            "Xtream sign-in failed. Check the server, username and password.",
            "No live data for NRL.",
            "Could not get video info",
            "This playlist has no guide. Add an XMLTV guide in Options.",
            "This channel is forbidden in your region.",
            "Your account is unauthorized.",
            "Playlist not found. Check the URL.",
            "No such title in your library.",
            "The guide is empty. Refresh to try again.",
            "The database is empty.",
            "This title is read-only.",
            "The recording was cancelled.",
            "This title has no release date.",
            "The guide has an invalid format. Choose another file.",
            "This file could not be parsed. Choose another file.",
            "The app cannot parse this file.",
            "The job was cancelled.",
            "The connection closed. Reconnect to continue.",
            "The certificate is not trusted.",
            "The network is unreachable. Check Wi-Fi.",
            "Your session timed out. Sign in again.",
            "Check the guide at line 12.",
            "The playlist has a syntax error. Check line 3.",
            "The guide is malformed. Choose another file.",
            "Invalid format: choose another file.",
        ).forEach { assertEquals(it, viewerErrorMessage(it)) }
    }

    @Test
    fun technicalTextGetsCalmCopy() {
        listOf(
            "org.json.JSONException: End of input at character 0",
            "java.lang.IllegalStateException: no source",
            "Unexpected token at line 1",
            "SSLHandshakeException: Trust anchor for certification path not found",
            "No value for url",
            "Internal Server Error",
            "Bad Gateway",
            "Not Found",
            "Too Many Requests",
            "com.aussie.tv.data.Iptv.parse(Iptv.kt:42)",
            "{\"error\":\"bad gateway\"}",
            "null",
            "at com.aussie.tv.data.Iptv.parse(Iptv.kt:42)\n\tat java.lang.Thread.run(Thread.java:1012)",
            "Unexpected character ('<' at line 1)",
            "Expected BEGIN_OBJECT but was STRING at line 1",
            "Unterminated string at line 1",
            "Duplicate key \"id\"",
            "Caused by: java.lang.NullPointerException",
            "Trust anchor for certification path not found",
            "400 Bad Request",
            "Malformed manifest",
            "Canceled",
            "Expected ':' after id",
            "Invalid URL host: foo",
            "near \"FROM\": syntax error",
        ).forEach { assertEquals(it, calm, viewerErrorMessage(it)) }
    }

    @Test
    fun parseAndCancellationMessagesGetCalmCopy() {
        listOf(
            "For input string: \"abc\"",
            "For input string: \"12.5\"",
            "Text '2026-13-01' could not be parsed at index 5",
            "Text '2026-12-09T25:00' could not be parsed: Invalid value for HourOfDay (25)",
            "DateTimeParseException: Text '09/12/2026' could not be parsed",
            "Unable to obtain LocalDate from TemporalAccessor: {},ISO resolved to 2026-12-09",
            "Unparseable date: \"09/13/2026\"",
            "Cannot parse null string",
            "Invalid format: \"2026-13-01\"",
            "Job was cancelled",
            "Job was canceled",
            "StandaloneCoroutine was cancelled",
            "Parent job is Cancelling",
            "Job has been cancelled",
            "JobCancellationException: Job was cancelled",
            "Invalid date: 2026-13-01",
            "lateinit property guide has not been initialized",
            "Index 0 out of bounds for length 0",
            "Cannot invoke \"String.length()\" because \"x\" is null",
        ).forEach { assertEquals(it, calm, viewerErrorMessage(it)) }
    }

    @Test
    fun databaseMessagesGetCalmCopy() {
        listOf(
            "no such table: guide",
            "no such column: title",
            "unable to open database file",
            "database is locked",
            "database disk image is malformed",
            "attempt to write a readonly database",
            "UNIQUE constraint failed: favourites.id",
            "SQLiteException: no such table: channels",
            "android.database.sqlite.SQLiteDatabaseCorruptException: database disk image is malformed",
            "file is encrypted or is not a database",
            "too many SQL variables",
            "database schema has changed",
            "unable to close due to unfinalized statements",
            "abort due to ROLLBACK",
            "SQL logic error",
            "database corruption detected",
            "no such trigger: x",
            "no such index: x",
            "no such view: x",
            "no such collation sequence: x",
        ).forEach { assertEquals(it, calm, viewerErrorMessage(it)) }
    }

    @Test
    fun knownFailuresGetActionableCopy() {
        assertEquals(
            "Can't load this right now. Try again shortly.",
            viewerErrorMessage("HTTP 500 Internal Server Error"),
        )
        assertEquals(
            "Can't load this right now. Try again shortly.",
            viewerErrorMessage("HTTP 502 Bad Gateway"),
        )
        listOf(
            "SocketTimeoutException: timeout",
            "Network is unreachable",
            "Connection closed",
            "Connection reset by peer",
            "Broken pipe",
            "Premature end of stream",
            "UnknownHostException: no.such.host",
            "stream was reset: CANCEL",
            "No address associated with hostname",
            "No route to host",
            "Software caused connection abort",
        ).forEach {
            assertEquals("Can't connect. Check your connection and try again.", viewerErrorMessage(it))
        }
    }

    @Test
    fun knownFailureTypesDoNotNeedMessageText() {
        val connect = "Can't connect. Check your connection and try again."
        assertEquals(connect, viewerErrorMessage(UnknownHostException("no.such.host")))
        assertEquals(connect, viewerErrorMessage(SocketTimeoutException("read timed out")))
        assertEquals(calm, viewerErrorMessage(SSLHandshakeException("cert")))
    }

    @Test
    fun rejectedRequestsPointToSettings() {
        listOf(
            "HTTP 400 Bad Request",
            "HTTP 401 Unauthorized",
            "HTTP 403 Forbidden",
            "HTTP 404 Not Found",
        ).forEach {
            assertEquals(
                "Can't load this right now. Check your settings and try again.",
                viewerErrorMessage(it),
            )
        }
    }

    @Test
    fun longMessagesAreReplaced() {
        assertEquals(calm, viewerErrorMessage("x".repeat(200)))
    }

    @Test
    fun blankMessagesAreReplaced() {
        assertEquals(calm, viewerErrorMessage(null))
        assertEquals(calm, viewerErrorMessage("   "))
    }
}
