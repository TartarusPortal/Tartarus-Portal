package com.v2ray.ang.ui.mobile.main.component

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TartarusBidiTextTest {

    @Test
    fun persianAnnouncementWithLatinRuns_isRtl() {
        // The shape Matin writes in the panel: Persian carrying an
        // English name, a version number, an emoji and an @handle.
        assertTrue(
            tartarusTextIsRtl(
                "هسته جدید Aether منتشر شد 🔥 نسخه 1.0.15 را از گیت‌هاب دانلود کنید\n" +
                    "چنل تلگرام @TartarusPortal"
            )
        )
    }

    @Test
    fun purePersian_isRtl() {
        assertTrue(tartarusTextIsRtl("سرور موقت"))
    }

    @Test
    fun englishAnnouncement_isLtr() {
        assertFalse(
            tartarusTextIsRtl("For Connecting To Muse Ai Use FreeGate Japan Servers")
        )
    }

    @Test
    fun mostlyLatinNameWithOnePersianWord_staysLtr() {
        assertFalse(tartarusTextIsRtl("Muse Ai - موقت"))
    }

    @Test
    fun splitFlagName_separatesFlagFromName() {
        // C2 tile: flag on top, name below, no duplication.
        assertEquals("🇸🇪" to "Sweden ¹", tartarusSplitFlagName("🇸🇪 Sweden ¹"))
        assertEquals("🇳🇱" to "Amsterdam ¹", tartarusSplitFlagName("🇳🇱 Amsterdam ¹"))
        // No flag: full name kept, empty flag (tile shows a globe).
        assertEquals("" to "Muse Ai - موقت", tartarusSplitFlagName("Muse Ai - موقت"))
        assertEquals("" to "Cloud CDN ¹", tartarusSplitFlagName("Cloud CDN ¹"))
    }

    @Test
    fun emptyAndNumbersOnly_areLtr() {
        assertFalse(tartarusTextIsRtl(""))
        assertFalse(tartarusTextIsRtl("1.0.15"))
    }
}
