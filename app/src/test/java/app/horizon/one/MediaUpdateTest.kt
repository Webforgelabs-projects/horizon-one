package app.horizon.one

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class MediaUpdateTest {
    @Test fun rangeMustCoverTheRemainder() {
        assertEquals(103L, validRange("bytes 100-102/103",100,3))
        assertEquals(103L, validRange("bytes 100-102/103",100,-1))
        for (header in listOf(null,"bytes 0-102/103","bytes 100-101/103","bytes 100-102/*",
            "bytes 100-102/102","bytes 100-102/999999999999999999999")) {
            assertEquals(-1L,validRange(header,100,3))
        }
        assertEquals(-1L,validRange("bytes 100-102/103",100,2))
    }

    @Test fun secureDirectVideoOnly() {
        for(url in listOf("blob:https://host/1.mp4","file:///path.webm","https://a:b@host/test.mp4",
            "https://host/test.mpd","https://host/a.m3u8","https://host/image?name=a.mp4","http://host/test.mp4"))
            assertNull(clip(url))
        assertEquals("https://host/news.MP4?sig=a",clip("https://host/news.MP4?sig=a#t=4")?.url)
        assertEquals("webm",clip("https://example.org/file","video/webm")?.format)
    }

    @Test fun rejectHtmlResponses() {
        assertFalse(videoHeader("<html>login required".toByteArray(),"video/mp4"))
        assertTrue(videoHeader("....ftypisom".toByteArray(),"video/mp4"))
        assertTrue(videoHeader(byteArrayOf(26,69,-33,-93)+ByteArray(24),"video/webm"))
    }

    @Test fun calendarExpiryAndClockRollback() {
        fun at(date:String) = LocalDate.parse(date).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val start=at("2024-01-31")
        for((interval,date) in mapOf("day" to "2024-02-01","week" to "2024-02-07","month" to "2024-02-29","quarter" to "2024-04-30")){
            assertTrue(expiredTab(start,at(date),interval))
            assertFalse(expiredTab(start,at(date)-1,interval))
            assertFalse(expiredTab(at(date),start,interval))
        }
        assertFalse(expiredTab(start,at("2026-01-01"),"never"))
        assertFalse(expiredTab(0,at("2026-01-01"),"day"))
    }
}
