package com.poyal.perilog

import com.poyal.perilog.calendar.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class GoogleCalendarTest {
    private val c = CalendarConnection(provider = "GOOGLE", account = "test@example.invalid", accountType = "com.google", calendarId = "calendar@example.invalid", calendarName = "검사")
    private val link = CalendarLink("link", c.id, "appointment", remoteId = "remote", createKey = "1234567890abcdef1234567890abcdef")
    private val event = CalendarEventRef("remote", "\"v1\"")
    private val payload = CalendarPayload("appointment", "병원 방문", "검사용", 1791790200000, 1791801000000, "Asia/Seoul")
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun owned(id: String = "remote") = json("""{"id":"$id","etag":"\"v1\"","status":"confirmed","extendedProperties":{"private":{"perilogApp":"test.app","perilogAppointment":"appointment"}}}""")
    private class FakeHttp(val responses: MutableList<CalendarHttpResponse>): CalendarHttp {
        val calls = mutableListOf<Triple<String, String, JsonObject?>>()
        val versions = mutableListOf<String?>()
        override suspend fun call(method: String, path: String, body: JsonObject?, ifMatch: String?): CalendarHttpResponse {
            calls += Triple(method, path, body)
            versions += ifMatch
            check(responses.isNotEmpty()) {"Unexpected request: $method $path"}
            return responses.removeAt(0)
        }
    }
    private fun response(code: Int, body: JsonObject = buildJsonObject {}) = CalendarHttpResponse(code, body)

    @Test fun updatesOnlyManagedFieldsPreservingRemindersAndLocation() = runBlocking {
        val http = FakeHttp(mutableListOf(response(200, owned())))
        GoogleCalendarGateway(c.account, "test.app", http).update(c, link, event, payload)
        assertEquals(listOf(event.etag), http.versions)
        val request = http.calls.single()
        assertEquals("PATCH", request.first)
        assertTrue(request.second.contains("calendar%40example.invalid"))
        val body = request.third!!
        assertFalse(body.containsKey("reminders")); assertFalse(body.containsKey("location")); assertFalse(body.containsKey("attendees"))
        assertEquals("병원 방문", body["summary"]!!.jsonPrimitive.content)
        assertEquals("Asia/Seoul", body["start"]!!.jsonObject["timeZone"]!!.jsonPrimitive.content)
    }

    @Test fun duplicateInsertUsesSameIdAndUpdatesTheExistingManagedEvent() = runBlocking {
        val http = FakeHttp(mutableListOf(response(409), response(200, owned(link.createKey)), response(200, owned(link.createKey))))
        assertEquals(link.createKey, GoogleCalendarGateway(c.account, "test.app", http).create(c, link, payload))
        assertEquals(listOf("POST", "GET", "PATCH"), http.calls.map {it.first})
        assertEquals(listOf(null, null, event.etag), http.versions)
        assertEquals(link.createKey, http.calls.first().third!!["id"]!!.jsonPrimitive.content)
    }

    @Test fun cancelledIdRequiresNewPersistedCreationId() = runBlocking {
        val http = FakeHttp(mutableListOf(response(409), response(200, json("""{"id":"${link.createKey}","status":"cancelled"}"""))))
        assertTrue(runCatching {GoogleCalendarGateway(c.account, "test.app", http).create(c, link, payload)}.exceptionOrNull() is CalendarMissingException)
        val gone = FakeHttp(mutableListOf(response(409), response(410)))
        assertTrue(runCatching {GoogleCalendarGateway(c.account, "test.app", gone).create(c, link, payload)}.exceptionOrNull() is CalendarMissingException)
    }

    @Test fun restoreFindsOnlyPrivateOwnedIdentityAcrossPages() = runBlocking {
        val http = FakeHttp(mutableListOf(response(404), response(200, json("""{"items":[],"nextPageToken":"page two"}""")),
            response(200, buildJsonObject {putJsonArray("items") {add(owned())}})))
        assertEquals(event, GoogleCalendarGateway(c.account, "test.app", http).find(c, link.copy(remoteId = null)))
        assertTrue(http.calls[1].second.contains("privateExtendedProperty=perilogAppointment%3Dappointment"))
        assertTrue(http.calls[2].second.contains("pageToken=page%20two"))
    }

    @Test fun mismatchedOwnershipStopsWithoutAnyWrite() = runBlocking {
        val http = FakeHttp(mutableListOf(response(200, json("""{"id":"remote","summary":"다른 개인 일정"}"""))))
        assertTrue(runCatching {GoogleCalendarGateway(c.account, "test.app", http).find(c, link)}.exceptionOrNull() is CalendarConflictException)
        assertEquals(listOf("GET"), http.calls.map {it.first})
    }

    @Test fun mismatchedEventIdsCannotBecomeOrOverwriteTheLink() = runBlocking {
        val http = FakeHttp(mutableListOf(response(200, owned("other")), response(201, owned("other")),
            response(409), response(200, owned("other"))))
        val gateway = GoogleCalendarGateway(c.account, "test.app", http)
        assertTrue(runCatching { gateway.find(c, link) }.exceptionOrNull() is CalendarConflictException)
        repeat(2) {
            assertTrue(runCatching { gateway.create(c, link, payload) }.exceptionOrNull() is CalendarConflictException)
        }
        assertEquals(listOf("GET", "POST", "POST", "GET"), http.calls.map { it.first })
    }

    @Test fun accountAccessFailureIsNotTreatedAsAnEventDeletion() = runBlocking {
        val http = FakeHttp(mutableListOf(response(403)))
        assertTrue(runCatching {GoogleCalendarGateway(c.account, "test.app", http).verify(c)}.exceptionOrNull() is CalendarAccessException)
        assertEquals(1, http.calls.size)
    }

    @Test fun rateLimitsRemainRetryableWhileDeleteOfAnAbsentEventSucceeds() = runBlocking {
        val http = FakeHttp(mutableListOf(response(403, json("""{"error":{"errors":[{"reason":"rateLimitExceeded"}]}}""")), response(410)))
        val gateway = GoogleCalendarGateway(c.account, "test.app", http)
        assertTrue(runCatching {gateway.update(c, link, event, payload)}.exceptionOrNull() is CalendarRetryException)
        gateway.delete(c, link, event)
    }

    @Test fun changesSinceOwnershipCheckRequireAnotherLookup() = runBlocking {
        val http = FakeHttp(mutableListOf(response(200, owned()), response(412), response(412)))
        val gateway = GoogleCalendarGateway(c.account, "test.app", http)
        val observed = requireNotNull(gateway.find(c, link))
        assertTrue(runCatching { gateway.update(c, link, observed, payload) }.exceptionOrNull() is CalendarRetryException)
        assertTrue(runCatching { gateway.delete(c, link, observed) }.exceptionOrNull() is CalendarRetryException)
        assertEquals(listOf("GET", "PATCH", "DELETE"), http.calls.map { it.first })
        assertEquals(listOf(null, event.etag, event.etag), http.versions)
    }

    @Test fun missingOrUnusableVersionNeverSendsAMutation() = runBlocking {
        val http = FakeHttp(mutableListOf())
        val gateway = GoogleCalendarGateway(c.account, "test.app", http)
        for (tag in listOf(null, "", "*", "W/\"old\"", "\"one\",\"two\"")) {
            val unversioned = event.copy(etag = tag)
            assertTrue(runCatching { gateway.delete(c, link, unversioned) }.exceptionOrNull() is CalendarConflictException)
            assertTrue(runCatching { gateway.update(c, link, unversioned, payload) }.exceptionOrNull() is CalendarConflictException)
        }
        assertTrue(http.calls.isEmpty())
    }

    @Test fun repeatedPageTokenStopsBothListingAndLookup() = runBlocking {
        val page = response(200, json("""{"items":[],"nextPageToken":"same"}"""))
        val http = FakeHttp(mutableListOf(page, page, response(404), page, page))
        val gateway = GoogleCalendarGateway(c.account, "test.app", http)
        assertTrue(runCatching { gateway.targets() }.exceptionOrNull() is CalendarRetryException)
        assertTrue(runCatching { gateway.find(c, link) }.exceptionOrNull() is CalendarRetryException)
        assertTrue(http.responses.isEmpty())
    }

    @Test fun listsWritableCalendarsAcrossPages() = runBlocking {
        val http = FakeHttp(mutableListOf(response(200, json("""{"items":[{"id":"one","summary":"첫번째","accessRole":"owner"},{"id":"readonly","accessRole":"reader"}],"nextPageToken":"two"}""")),
            response(200, json("""{"items":[{"id":"two","summary":"두번째","accessRole":"writer"}]}"""))))
        assertEquals(listOf("one", "two"), GoogleCalendarGateway(c.account, "test.app", http).targets().map {it.id})
    }
}
