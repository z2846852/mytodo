package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class AlbumTransferRateTest {
    @Test fun resumeAndDuplicatesDoNotCountAsNewTraffic() {
        val rate = AlbumTransferRate()
        rate.beginItem()
        rate.ack(1024, 1000)
        assertEquals(0L, rate.speed(1000))
        rate.ack(2048, 2000)
        assertEquals(1024L, rate.speed(2000))
        rate.beginItem()
        rate.ack(500000, 2200)
        assertEquals(1024L, rate.speed(2000))
        assertEquals(0L, rate.speed(6000))
    }
}
