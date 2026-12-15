package org.jrs82.fsclock.mobile.gps

import org.junit.Assert.*
import org.junit.Test

class CarPresentationTest {
    @Test fun duplicateCarNamesShowAddressSuffix() {
        val names = mapOf("00:00:00:01:E0:EC" to "Golf", "00:00:00:02:FE:ED" to "Golf", "zz" to "Volvo")
        assertEquals(listOf("Golf (…E0:EC)", "Golf (…FE:ED)", "Volvo"), distinctCarNames(names).values.toList())
    }
}
