package dev.miyabisun.homebutler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ShareFileMetaResolverTest {

    @Test
    fun resolvesCsvFromDisplayNameAndOctetStream() {
        val meta = ShareFileMetaResolver.resolve(
            displayName = "moneytree_202612.csv",
            uriLastSegment = "document:123",
            resolverMime = "application/octet-stream",
            intentMime = "application/octet-stream",
        )
        assertEquals("moneytree_202612.csv", meta.displayName)
        assertEquals("text/csv", meta.mimeType)
    }

    @Test
    fun resolvesXlsxFromMimeWhenExtensionMissing() {
        val meta = ShareFileMetaResolver.resolve(
            displayName = "export_december",
            uriLastSegment = null,
            resolverMime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            intentMime = null,
        )
        assertEquals("export_december.xlsx", meta.displayName)
        assertEquals(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            meta.mimeType,
        )
    }

    @Test
    fun resolvesPdfFromExtensionWhenMimeMissing() {
        val meta = ShareFileMetaResolver.resolve(
            displayName = null,
            uriLastSegment = "statement_202612.pdf",
            resolverMime = null,
            intentMime = null,
        )
        assertEquals("statement_202612.pdf", meta.displayName)
        assertEquals("application/pdf", meta.mimeType)
    }

    @Test
    fun sanitizesPathTraversalInFilename() {
        val meta = ShareFileMetaResolver.resolve(
            displayName = "../../evil/dir/bill.pdf",
            uriLastSegment = null,
            resolverMime = "application/pdf",
            intentMime = null,
        )
        assertFalse(meta.displayName.contains("/"))
        assertFalse(meta.displayName.contains(".."))
        assertEquals("bill.pdf", meta.displayName)
    }

    @Test
    fun resolvesSpecificImageMimeFromExtensionWhenIntentMimeIsWildcardImage() {
        val jpg = ShareFileMetaResolver.resolve(
            displayName = "page1.jpg",
            uriLastSegment = null,
            resolverMime = null,
            intentMime = "image/*",
        )
        assertEquals("image/jpeg", jpg.mimeType)

        val webp = ShareFileMetaResolver.resolve(
            displayName = "page2.webp",
            uriLastSegment = null,
            resolverMime = null,
            intentMime = "image/*",
        )
        assertEquals("image/webp", webp.mimeType)
    }
}
