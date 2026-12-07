package com.notifilter.service.reliability

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReliabilityTest {
    @Test fun `access is enabled only when our package is in the list`() {
        assertTrue(NotificationAccessChecker({ setOf("a.b", "com.notifilter") }, "com.notifilter").isEnabled())
        assertFalse(NotificationAccessChecker({ setOf("a.b") }, "com.notifilter").isEnabled())
        assertFalse(NotificationAccessChecker({ emptySet() }, "com.notifilter").isEnabled())
    }

    @Test fun `a failing lookup counts as not enabled`() {
        assertFalse(NotificationAccessChecker({ error("boom") }, "com.notifilter").isEnabled())
    }

    @Test fun `hints by manufacturer`() {
        for (m in listOf("Xiaomi", "xiaomi", "Redmi", "POCO")) assertEquals("Xiaomi", DeviceHints.forManufacturer(m)?.maker)
        assertEquals("Samsung", DeviceHints.forManufacturer("samsung")?.maker)
        for (m in listOf("HUAWEI", "Honor")) assertEquals("Huawei", DeviceHints.forManufacturer(m)?.maker)
        assertNull(DeviceHints.forManufacturer("Google"))
        assertNull(DeviceHints.forManufacturer(""))
        assertNull(DeviceHints.forManufacturer(null))
    }

    @Test fun `hint texts are Ukrainian and not empty`() {
        for (m in listOf("xiaomi", "samsung", "huawei")) {
            val h = DeviceHints.forManufacturer(m)
            assertNotNull(h)
            assertTrue(h!!.title.isNotBlank() && h.text.any { it in 'а'..'я' })
        }
    }
}
