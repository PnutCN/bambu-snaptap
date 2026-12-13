// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.vision

import com.google.android.datatransport.Encoding
import com.google.android.datatransport.Event
import com.google.android.datatransport.cct.CCTDestination
import com.google.android.datatransport.runtime.TransportRuntime
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineOcrTransportTest {
    @Test fun bundledOcrLoggingDoesNotSerializeOrDeliverEvents() {
        val destination = CCTDestination.INSTANCE
        assertTrue(destination.supportedEncodings.isEmpty())
        val factory = TransportRuntime.getInstance().newFactory(destination)
        for (encoding in listOf("proto", "json")) {
            val sink = factory.getTransport("MLKit", ByteArray::class.java, Encoding.of(encoding)) {
                error("Offline OCR should never invoke a telemetry encoder")
            }
            sink.send(Event.ofData(byteArrayOf(1)))
            sink.send(Event.ofTelemetry(byteArrayOf(2)))
        }
    }
}
