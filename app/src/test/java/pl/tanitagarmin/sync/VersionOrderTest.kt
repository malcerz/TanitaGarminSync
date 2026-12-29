package pl.tanitagarmin.sync
import org.junit.Assert.*
import org.junit.Test
class VersionOrderTest {
    @Test fun comparesNumericVersions() {
        assertTrue(VersionOrder.isNewer("v0.10.0", "0.4.0"))
        assertTrue(VersionOrder.isNewer("v1.0.0", "0.99.99"))
        assertFalse(VersionOrder.isNewer("v0.4.0", "0.4.0"))
        assertFalse(VersionOrder.isNewer("v0.3.9", "0.4.0"))
        assertFalse(VersionOrder.isNewer("v1.0.0-rc1", "0.4.0"))
        assertFalse(VersionOrder.isNewer("invalid", "0.4.0"))
    }
}
