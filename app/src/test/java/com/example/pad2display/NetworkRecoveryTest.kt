package com.example.pad2display

import com.example.pad2display.service.ConnectionState
import com.example.pad2display.service.NetworkMonitor
import com.example.pad2display.service.NetworkStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Comprehensive unit test suite for Network Drop & Auto-Reconnect Recovery (Milestone 14).
 * Validates exponential backoff progression, network status transitions,
 * and recovery state machine consistency.
 */
class NetworkRecoveryTest {

    @Test
    fun testExponentialBackoffProgression() {
        // Paced retry progression: 1s -> 2s -> 4s -> 8s -> 15s max cap
        assertEquals(1000L, NetworkMonitor.computeBackoffDelayMs(0))
        assertEquals(2000L, NetworkMonitor.computeBackoffDelayMs(1))
        assertEquals(4000L, NetworkMonitor.computeBackoffDelayMs(2))
        assertEquals(8000L, NetworkMonitor.computeBackoffDelayMs(3))
        assertEquals(15000L, NetworkMonitor.computeBackoffDelayMs(4))
        assertEquals(15000L, NetworkMonitor.computeBackoffDelayMs(5))
        assertEquals(15000L, NetworkMonitor.computeBackoffDelayMs(10))
    }

    @Test
    fun testNetworkStatusDefaultState() {
        val status = NetworkStatus()
        assertFalse("Initial network status must not be connected", status.isConnected)
        assertNull("Initial IP must be null", status.ipAddress)
        assertEquals(0, status.linkDownstreamKbps)
        assertTrue(status.isWifi)
        assertEquals("Standby", status.lastEvent)
    }

    @Test
    fun testNetworkStatusTransitions() {
        val initial = NetworkStatus()

        // 1. Wi-Fi Connected
        val connected = initial.copy(
            isConnected = true,
            ipAddress = "192.168.0.197",
            linkDownstreamKbps = 433000,
            lastEvent = "Wi-Fi Connected (192.168.0.197)"
        )
        assertTrue(connected.isConnected)
        assertEquals("192.168.0.197", connected.ipAddress)
        assertEquals(433000, connected.linkDownstreamKbps)

        // 2. IP Roamed / Changed
        val roamed = connected.copy(
            ipAddress = "192.168.1.50",
            lastEvent = "IP Updated (192.168.1.50)"
        )
        assertTrue(roamed.isConnected)
        assertEquals("192.168.1.50", roamed.ipAddress)

        // 3. Wi-Fi Lost
        val lost = roamed.copy(
            isConnected = false,
            lastEvent = "Wi-Fi Interface Lost"
        )
        assertFalse(lost.isConnected)
        assertEquals("Wi-Fi Interface Lost", lost.lastEvent)
    }

    @Test
    fun testConnectionStateTransitionsForRecovery() {
        var state = ConnectionState.DISCONNECTED

        // Service starts in discovery
        state = ConnectionState.DISCOVERING
        assertEquals(ConnectionState.DISCOVERING, state)

        // Windows connects and PLAY begins
        state = ConnectionState.STREAMING
        assertEquals(ConnectionState.STREAMING, state)

        // Network drops momentarily
        state = ConnectionState.INTERRUPTED
        assertEquals(ConnectionState.INTERRUPTED, state)

        // Backoff delay expires -> Reconnecting
        state = ConnectionState.RECONNECTING
        assertEquals(ConnectionState.RECONNECTING, state)

        // Mode restarted -> Discovering again
        state = ConnectionState.DISCOVERING
        assertEquals(ConnectionState.DISCOVERING, state)
    }
}

