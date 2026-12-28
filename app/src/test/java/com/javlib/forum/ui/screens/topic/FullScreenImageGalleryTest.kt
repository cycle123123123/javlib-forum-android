package com.javlib.forum.ui.screens.topic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FullScreenImageGalleryTest {

    @Test
    fun resolveImageGallery_returnsNullWhenAllBlank() {
        assertNull(resolveImageGallery(emptyList(), 0))
        assertNull(resolveImageGallery(listOf("", "   "), 0))
    }

    @Test
    fun resolveImageGallery_preservesSelectedImageWhenEarlierUrlsAreBlank() {
        val resolved = resolveImageGallery(
            imageUrls = listOf("", "https://example.com/1.jpg", " ", "https://example.com/2.jpg"),
            initialIndex = 3
        )
        assertEquals(
            ResolvedImageGallery(
                urls = listOf("https://example.com/1.jpg", "https://example.com/2.jpg"),
                initialIndex = 1
            ),
            resolved
        )
    }

    @Test
    fun resolveImageGallery_clampsOutOfBoundsInitialIndex() {
        val urls = listOf("https://example.com/1.jpg", "https://example.com/2.jpg")
        assertEquals(0, resolveImageGallery(urls, -5)?.initialIndex)
        assertEquals(1, resolveImageGallery(urls, 99)?.initialIndex)
    }
}
