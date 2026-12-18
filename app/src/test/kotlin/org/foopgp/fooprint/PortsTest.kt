package org.foopgp.fooprint

import org.junit.Assert.assertEquals
import org.junit.Test

class PortsTest {
    @Test fun `padded USB strings give the same words`() {
        val words = (usbWords("PeriPage Printer\u0000") + usbWords(" Printer \u0000\u0000")).distinct()
        assertEquals(listOf("PeriPage", "Printer"), words)
    }
}
