package dev.miyabisun.homebutler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaStoreUriParserTest {

    @Test
    fun resolvesDirectMediaStoreUri() {
        val direct = "content://media/external/images/media/12345"
        assertEquals(direct, MediaStoreUriParser.extractMediaStoreUriString(direct))
        assertFalse(MediaStoreUriParser.isWrapperUri(direct))
    }

    @Test
    fun resolvesSafMediaDocumentsUri() {
        val saf = "content://com.android.providers.media.documents/document/image%3A54321"
        assertEquals(
            "content://media/external/images/media/54321",
            MediaStoreUriParser.extractMediaStoreUriString(saf),
        )
    }

    @Test
    fun resolvesGooglePhotosEncodedWrapperUri() {
        val wrapper = "content://com.google.android.apps.photos.contentprovider/-1/1/" +
            "content%3A%2F%2Fmedia%2Fexternal%2Fimages%2Fmedia%2F98765/ORIGINAL/NONE/image%2Fjpeg/11223344"
        assertEquals(
            "content://media/external/images/media/98765",
            MediaStoreUriParser.extractMediaStoreUriString(wrapper),
        )
        assertTrue(MediaStoreUriParser.isWrapperUri(wrapper))
    }

    @Test
    fun resolvesWrapperUriWithMediaUriInQueryParameter() {
        val wrapper = "content://com.example.gallery.provider/share?target=content%3A%2F%2Fmedia%2Fexternal%2Fimages%2Fmedia%2F42&mode=view"
        assertEquals(
            "content://media/external/images/media/42",
            MediaStoreUriParser.extractMediaStoreUriString(wrapper),
        )
        assertTrue(MediaStoreUriParser.isWrapperUri(wrapper))
    }

    @Test
    fun returnsNullForUnresolvableOrNonContentUris() {
        assertNull(MediaStoreUriParser.extractMediaStoreUriString("file:///storage/emulated/0/DCIM/a.jpg"))
        assertNull(MediaStoreUriParser.extractMediaStoreUriString("content://com.example.app.fileprovider/cache/a.jpg"))
        assertNull(MediaStoreUriParser.extractMediaStoreUriString("content://com.google.android.apps.photos.contentprovider/-1/1/mediakey%3A%2F%2Flocal/ORIGINAL/NONE/image%2Fjpeg/1"))
        assertNull(MediaStoreUriParser.extractMediaStoreUriString(""))
    }

    @Test
    fun queueFilePartCodec_roundTripsParts() {
        val parts = listOf(
            QueueFilePart("p1.jpg", "image/jpeg", "/tmp/p1.jpg", 1024L),
            QueueFilePart("p2.png", "image/png", "/tmp/p2.png", 2048L),
        )
        val json = QueueFilePartCodec.encode(parts)
        val decoded = QueueFilePartCodec.decode(json)
        assertEquals(parts, decoded)
    }

    @Test
    fun queueFilePartCodec_handlesNullAndBlankSafely() {
        assertEquals(emptyList<QueueFilePart>(), QueueFilePartCodec.decode(null))
        assertEquals(emptyList<QueueFilePart>(), QueueFilePartCodec.decode(""))
        assertEquals(emptyList<QueueFilePart>(), QueueFilePartCodec.decode("not-json"))
    }
}
