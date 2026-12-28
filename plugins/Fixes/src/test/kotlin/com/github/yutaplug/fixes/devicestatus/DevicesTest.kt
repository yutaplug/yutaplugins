package com.github.yutaplug.fixes.devicestatus

import org.junit.Assert.assertEquals
import org.junit.Test

class DevicesTest {
    @Test
    fun keepsEachDevicesStatus() {
        var devices = Devices.with(0, Devices.COMPUTER, Devices.IDLE)
        devices = Devices.with(devices, Devices.PHONE, Devices.ONLINE)
        devices = Devices.with(devices, Devices.VR, Devices.DND)
        assertEquals(Devices.IDLE, Devices.statusOn(devices, Devices.COMPUTER))
        assertEquals(Devices.NONE, Devices.statusOn(devices, Devices.BROWSER))
        assertEquals(Devices.ONLINE, Devices.statusOn(devices, Devices.PHONE))
        assertEquals(Devices.DND, Devices.statusOn(devices, Devices.VR))
    }

    @Test
    fun oneDeviceHasTheShownStatus() {
        val phone = Devices.with(0, Devices.PHONE, Devices.ONLINE)
        assertEquals(Devices.with(0, Devices.PHONE, Devices.DND), Devices.onlyOneAs(phone, Devices.DND))
        val both = Devices.with(phone, Devices.COMPUTER, Devices.IDLE)
        assertEquals(both, Devices.onlyOneAs(both, Devices.DND))
        assertEquals(0, Devices.onlyOneAs(0, Devices.ONLINE))
    }

    @Test
    fun dotShowsTheDeviceWithTheShownStatus() {
        var devices = Devices.with(0, Devices.COMPUTER, Devices.IDLE)
        devices = Devices.with(devices, Devices.CONSOLE, Devices.ONLINE)
        assertEquals(Devices.CONSOLE, Devices.main(devices, Devices.ONLINE))
        assertEquals(Devices.COMPUTER, Devices.main(devices, Devices.DND))
        assertEquals(-1, Devices.main(0, Devices.ONLINE))
    }
}
