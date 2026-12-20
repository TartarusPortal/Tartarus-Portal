package com.v2ray.ang.handler

import com.v2ray.ang.handler.TartarusPanelSync.TartarusAppConfig
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TartarusInAppUpdateTest {

    @Test
    fun offModeNeverShows() {
        val config = TartarusAppConfig(
            latest_version = "1.0.21",
            update_mode = "off",
        )
        assertFalse(TartarusInAppUpdate.shouldShow(config, "1.0.20"))
        assertFalse(TartarusInAppUpdate.isForced(config))
    }

    @Test
    fun optionalShowsOnlyWhenNewer() {
        val config = TartarusAppConfig(
            latest_version = "1.0.21",
            update_mode = "optional",
        )
        assertTrue(TartarusInAppUpdate.shouldShow(config, "1.0.20"))
        assertFalse(TartarusInAppUpdate.shouldShow(config, "1.0.21"))
        assertFalse(TartarusInAppUpdate.isForced(config))
    }

    @Test
    fun forcedModeBlocks() {
        val config = TartarusAppConfig(
            latest_version = "1.0.21",
            update_mode = "forced",
        )
        assertTrue(TartarusInAppUpdate.shouldShow(config, "1.0.20"))
        assertTrue(TartarusInAppUpdate.isForced(config))
    }

    @Test
    fun emptyModeDefaultsOptional() {
        val config = TartarusAppConfig(latest_version = "1.0.21")
        assertTrue(TartarusInAppUpdate.shouldShow(config, "1.0.20"))
        assertFalse(TartarusInAppUpdate.isForced(config))
    }
}
