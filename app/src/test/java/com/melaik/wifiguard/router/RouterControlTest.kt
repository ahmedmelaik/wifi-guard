package com.melaik.wifiguard.router

import java.net.InetAddress
import java.net.ServerSocket
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterControlTest {
    private class MemoryStore : RouterStore {
        val routers = mutableMapOf<String, SavedRouter>()
        val lists = mutableMapOf<String, List<BlockedDevice>>()

        override fun load(address: String) = routers[address]
        override fun save(router: SavedRouter) = routers.set(router.address, router)
        override fun forget(address: String) {
            routers -= address
            lists -= address
        }
        override fun loadBlocked(address: String) = lists[address].orEmpty()
        override fun saveBlocked(address: String, devices: List<BlockedDevice>) = lists.set(address, devices)
    }

    private val store = MemoryStore()
    private val asked = mutableListOf<String>()
    private val control = RouterControl(store) { address ->
        asked += address
        // Nothing listens on this port any more.
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        RouterHttp("127.0.0.1", port) { it.openConnection() as java.net.HttpURLConnection }
    }

    private fun save(network: String?) = store.save(SavedRouter("192.168.1.1", network, "ZTE", "", "secret"))

    @Test
    fun aSavedSignInIsOnlyForItsOwnNetwork() {
        save("Home")
        control.useRouter("192.168.1.1", "Cafe")
        assertFalse(control.state.value.signedIn)
        control.useRouter(null, null)
        control.useRouter("192.168.1.1", "Home")
        assertTrue(control.state.value.signedIn)
        assertTrue("looking at a router sends it nothing", asked.isEmpty())
    }

    @Test
    fun changingToAnotherNetworkWithTheSameAddressSignsOut() {
        save("Home")
        control.useRouter("192.168.1.1", "Home")
        control.useRouter("192.168.1.1", "Cafe")
        assertFalse(control.state.value.signedIn)
    }

    @Test
    fun theRouterIsOnlyAskedForItsListAfterSigningIn() = runBlocking {
        control.useRouter("192.168.1.1", "Home")
        assertEquals(null, control.connectedDevices("192.168.1.5"))
        assertTrue(asked.isEmpty())
        control.useRouter(null, null)
        save("Home")
        control.useRouter("192.168.1.1", "Home")
        assertEquals(null, control.connectedDevices("192.168.1.5"))
        assertTrue(asked.isNotEmpty() && control.state.value.signedIn && control.state.value.problem == null)
    }

    @Test
    fun aRouterThatIsAwayIsReportedAndTheSignInIsKept() = runBlocking {
        save("Home")
        control.useRouter("192.168.1.1", "Home")
        control.block("192.168.1.20", "Guest")
        val state = control.state.value
        assertEquals(RouterProblem.NO_ANSWER, state.problem?.kind)
        assertTrue(state.signedIn && state.busy.isEmpty() && state.blockedByIp.isEmpty())
    }
}
