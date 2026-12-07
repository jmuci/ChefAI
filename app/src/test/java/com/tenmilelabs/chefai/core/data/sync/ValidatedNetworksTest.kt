package com.tenmilelabs.chefai.core.data.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ValidatedNetworksTest {

    @Test
    fun `losing the only validated network goes offline`() {
        // Given wifi is up and validated
        val networks = ValidatedNetworks<String>()
        assertTrue(networks.update("wifi", validated = true))

        // When it is lost
        val online = networks.remove("wifi")

        // Then the device is offline
        assertFalse(online)
    }

    @Test
    fun `losing one of two validated networks stays online`() {
        val networks = ValidatedNetworks<String>()
        networks.update("wifi", validated = true)
        networks.update("cell", validated = true)

        assertTrue(networks.remove("wifi"))
    }

    @Test
    fun `a network that loses validation no longer counts`() {
        val networks = ValidatedNetworks<String>()
        networks.update("wifi", validated = true)

        assertFalse(networks.update("wifi", validated = false))
    }

    @Test
    fun `an unvalidated network does not hide a validated one`() {
        // Given cell is validated
        val networks = ValidatedNetworks<String>()
        networks.update("cell", validated = true)

        // When a captive-portal wifi reports no validation
        val online = networks.update("wifi", validated = false)

        // Then cell still keeps the device online
        assertTrue(online)
    }

    @Test
    fun `removing an unknown network changes nothing`() {
        val networks = ValidatedNetworks<String>()

        assertFalse(networks.remove("wifi"))
    }
}
