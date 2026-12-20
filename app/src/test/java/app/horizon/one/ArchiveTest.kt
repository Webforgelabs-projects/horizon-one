package app.horizon.one

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ArchiveTest {
    @Test fun validateMatchingBoundary() {
        val f=File.createTempFile("offline",".mht")
        try {
            val head="Content-Type: multipart/related;\r\n boundary=\"----test\"\r\n\r\n------test\r\nContent-Type: text/html\r\n\r\nHello\r\n"
            for (end in listOf("", "--","------other--","------test-")) {
                f.writeText(head+end)
                assertFalse(completeArchive(f))
            }
            f.writeText(head+"------test--\r\n")
            assertTrue(completeArchive(f))
        } finally { f.delete() }
    }
}
