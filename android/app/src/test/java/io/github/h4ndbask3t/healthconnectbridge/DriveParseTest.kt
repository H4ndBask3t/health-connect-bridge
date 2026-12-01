package io.github.h4ndbask3t.healthconnectbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.OffsetDateTime

class DriveParseTest {
    private val page1 = """
        {"nextPageToken":"tok-2","files":[
          {"id":"1AbC","name":"2026-11-29.json","mimeType":"application/json","md5Checksum":"aa11","version":"12",
           "modifiedTime":"2026-11-30T03:15:00.123Z","size":"321"},
          {"id":"1Fold","name":"processed","mimeType":"application/vnd.google-apps.folder","modifiedTime":"2026-11-01T00:00:00Z"},
          {"id":"1Doc","name":"notes","mimeType":"application/vnd.google-apps.document","modifiedTime":"2026-11-01T00:00:00Z"},
          {"id":"1Txt","name":"2026-11-28.json","mimeType":"text/plain","version":"3","modifiedTime":"2026-11-29T01:00:00Z"}
        ]}""".trimIndent()

    @Test fun parsesFilesSkipsFoldersAndDocsAndReturnsPageToken() {
        val (files, next) = Drive.parseFileList(page1)
        assertEquals("tok-2", next)
        assertEquals(listOf("2026-11-29.json", "2026-11-28.json"), files.map { it.name })
        val f = files[0]
        assertEquals("1AbC", f.ref)
        assertEquals("12:aa11", f.eTag)
        assertEquals(OffsetDateTime.parse("2026-11-30T03:15:00Z").toEpochSecond(), f.lastModifiedEpochSec)
        assertNull(f.downloadUrl)
        assertEquals("3:2026-11-29T01:00:00Z", files[1].eTag)   // no md5 -> modifiedTime
    }

    @Test fun lastPageAndEmptyResponses() {
        val (files, next) = Drive.parseFileList("""{"files":[]}""")
        assertEquals(0, files.size); assertNull(next)
        assertEquals(0, Drive.parseFileList("{}").first.size)
    }

    @Test fun driveFilesFeedThePlanner() {
        val planned = Inbox.plan(Drive.parseFileList(page1).first, mapOf("2026-11-28.json" to "3:2026-11-29T01:00:00Z"),
            java.time.LocalDate.of(2026, 11, 30))
        assertEquals(listOf("2026-11-29.json"), planned.map { it.name })
    }

    @Test fun folderLookup() {
        assertEquals("1Fold", Drive.parseFirstId("""{"files":[{"id":"1Fold","name":"inbox"},{"id":"1Other","name":"inbox"}]}"""))
        assertNull(Drive.parseFirstId("""{"files":[]}"""))
        assertEquals("1A2b3C4d5E6f", Drive.folderIdFromSetting("id:1A2b3C4d5E6f"))
        assertEquals("1A2b3C4d5E6f_-x", Drive.folderIdFromSetting("https://drive.google.com/drive/folders/1A2b3C4d5E6f_-x?usp=sharing"))
        assertNull(Drive.folderIdFromSetting("HealthBridge/inbox"))
        assertEquals("My\\'s \\\\ inbox", Drive.escape("My's \\ inbox"))
    }

    @Test fun oneDriveChildrenParsing() {
        val (files, next) = Graph.parseChildren("""{"@odata.nextLink":"https://graph/next","value":[
            {"id":"OD1","name":"2026-11-29.json","eTag":"\"{X},2\"","lastModifiedDateTime":"2026-11-30T03:00:00Z",
             "@microsoft.graph.downloadUrl":"https://dl/1","file":{"mimeType":"application/json"}},
            {"id":"OD2","name":"processed","lastModifiedDateTime":"2026-11-30T03:00:00Z","folder":{"childCount":0}}]}""")
        assertEquals("https://graph/next", next)
        assertEquals(1, files.size)
        assertEquals("https://dl/1", files[0].downloadUrl)
        assertEquals("OD1", files[0].ref)
    }
}
