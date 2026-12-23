package pl.northstar.lists.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class ApiTest {
    @Test
    fun `a valid response is read and unknown fields are ignored`() {
        val release = decodeResponse<AppRelease>("""{"versionCode":7,"versionName":"0.5.0","size":10,"sha256":"ab","new":1}""")
        assertEquals(AppRelease(7, "0.5.0", 10, "ab"), release)
    }

    // The app closed on every start when such an answer was not treated as a network error.
    @Test
    fun `a version code out of range is a network error`() {
        assertThrows(IOException::class.java) { decodeResponse<AppRelease>("""{"versionCode":3000000000}""") }
    }

    @Test
    fun `a page that is not JSON is a network error`() {
        for (body in listOf("<html><body>Sign in to Wi-Fi</body></html>", "")) {
            assertThrows(IOException::class.java) { decodeResponse<AppRelease>(body) }
            assertThrows(IOException::class.java) { decodeResponse<SyncResponse>(body) }
            assertThrows(IOException::class.java) { decodeResponse<LoginResponse>(body) }
        }
    }

    @Test
    fun `a response without required fields is a network error`() {
        assertThrows(IOException::class.java) { decodeResponse<SyncResponse>("""{"ok":true}""") }
    }
}
