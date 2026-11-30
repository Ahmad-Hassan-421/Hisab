package com.example.hisab.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileImageUrlTest {
    @Test fun privateLegacyResolutionAcceptsOnlyKnownOriginsAndSafeUploadNames() {
        val name = "b4e7622c-ea66-453b-9408-a4700523f802.png"
        assertEquals(name, Constants.legacyUploadName("/static/uploads/$name"))
        assertEquals(name, Constants.legacyUploadName(Constants.API_BASE_URL + "static/uploads/$name"))
        assertEquals(name, Constants.legacyUploadName("http://192.168.10.4:8080/static/uploads/$name"))
        assertNull(Constants.legacyUploadName("https://example.invalid/static/uploads/$name"))
        assertNull(Constants.legacyUploadName("/static/uploads/../$name"))
        assertNull(Constants.legacyUploadName("/static/uploads/$name?token=example"))
    }
    @Test
    fun usesLocalFallbackForMissingLegacyDefaultAndNonNetworkImages() {
        listOf(
            null, "", "   ", Constants.DEFAULT_GOOGLE_AVATAR_URL, "/static/default_profile.png",
            "https://example.invalid/static/default_profile.png", "content://example/avatar", "file:///tmp/avatar",
            "/static/%2e%2e/profile.png", "https://user:password@example.invalid/profile.png"
        ).forEach { assertNull(it, Constants.profileImageUrl(it)) }
    }

    @Test
    fun acceptsPortableUploadsAndExistingNetworkImages() {
        assertEquals(Constants.API_BASE_URL.trimEnd('/') + "/static/uploads/profile.png",
            Constants.profileImageUrl("/static/uploads/profile.png"))
        assertEquals("https://example.invalid/profile.png", Constants.profileImageUrl("https://example.invalid/profile.png"))
    }
}
