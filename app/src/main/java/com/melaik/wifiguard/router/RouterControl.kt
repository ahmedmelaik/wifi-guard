package com.melaik.wifiguard.router

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A sign-in that worked, kept so that blocking later takes one tap. */
data class SavedRouter(val address: String, val network: String?, val brand: String, val user: String, val password: String)

data class BlockedDevice(val mac: String, val name: String?)

interface RouterStore {
    fun load(address: String): SavedRouter?
    fun save(router: SavedRouter)
    fun forget(address: String)
    fun loadBlocked(address: String): List<BlockedDevice>
    fun saveBlocked(address: String, devices: List<BlockedDevice>)
}

data class RouterState(
    val address: String? = null,
    val brand: String? = null,
    val signedIn: Boolean = false,
    val signingIn: Boolean = false,
    /** IP or MAC addresses with a change under way. */
    val busy: Set<String> = emptySet(),
    val blocked: List<BlockedDevice> = emptyList(),
    /** Devices blocked since the last scan by the IP address they had, so their row can offer to unblock them. */
    val blockedByIp: Map<String, BlockedDevice> = emptyMap(),
    val problem: Problem? = null,
) {
    data class Problem(val kind: RouterProblem, val duringSignIn: Boolean)
}

/** Blocks devices through the router of the current network. */
class RouterControl(private val store: RouterStore, private val http: (String) -> RouterHttp) {
    private val mutableState = MutableStateFlow(RouterState())
    val state: StateFlow<RouterState> = mutableState

    // Routers accept one change at a time, and some allow only one signed-in page.
    private val lock = Mutex()
    private var client: RouterClient? = null
    private var signedInAt = 0L
    private var network: String? = null

    /** Points at the router of the network the phone is on now. Sends nothing to it. */
    fun useRouter(address: String?, networkName: String?) {
        val sameAddress = address == mutableState.value.address
        // Two networks often use the same router address, so a changed name counts as another router.
        val renamed = networkName != null && network != null && networkName != network
        network = networkName ?: network.takeIf { sameAddress }
        if (sameAddress && !renamed) return
        client = null
        val saved = address?.let(::usable)
        mutableState.value = RouterState(
            address = address,
            brand = saved?.brand,
            signedIn = saved != null,
            blocked = if (saved != null) store.loadBlocked(address) else emptyList(),
        )
    }

    /** Many networks share an address like 192.168.1.1, so the password stays with the network it is for. */
    private fun usable(address: String): SavedRouter? =
        store.load(address)?.takeIf { it.network == null || network == null || it.network == network }

    suspend fun signIn(user: String, password: String): Boolean {
        val address = mutableState.value.address ?: return false
        mutableState.update { it.copy(signingIn = true, problem = null) }
        val problem = attempt {
            val found = RouterClient.detect { http(address) } ?: throw RouterException(RouterProblem.NOT_SUPPORTED)
            val name = user.ifBlank { found.defaultUser.orEmpty() }
            found.signIn(name, password)
            // Read the list now: a router that cannot block should say so before the first tap.
            val blocked = found.blocked()
            client = found
            signedInAt = System.nanoTime()
            store.save(SavedRouter(address, network, found.brand, name, password))
            remember(address, blocked)
            mutableState.update { it.copy(brand = found.brand, signedIn = true) }
        }
        mutableState.update { it.copy(signingIn = false, problem = problem?.let { p -> RouterState.Problem(p, true) }) }
        return problem == null
    }

    suspend fun signOut() = lock.withLock {
        val address = mutableState.value.address ?: return@withLock
        client = null
        withContext(Dispatchers.IO) { store.forget(address) }
        mutableState.value = RouterState(address = address)
    }

    suspend fun block(ip: String, name: String?) = change(ip) { router ->
        val mac = router.devices().firstOrNull { it.ip == ip }?.mac ?: throw RouterException(RouterProblem.NOT_CONFIRMED)
        router.setBlocked(mac, name, true)
        BlockedDevice(mac, name).also { device -> mutableState.update { it.copy(blockedByIp = it.blockedByIp + (ip to device)) } }
    }

    /** The devices the router says are connected, or null when it cannot be asked or its list cannot be trusted. */
    suspend fun connectedDevices(ownIp: String): List<RouterDevice>? {
        val address = mutableState.value.takeIf { it.signedIn }?.address ?: return null
        var devices: List<RouterDevice>? = null
        val problem = attempt {
            val router = connected(address)
            // This phone is connected, so a list without it is not the list of connected devices.
            if (router.listsOnlyConnected) devices = router.devices().takeIf { list -> list.any { it.ip == ownIp } }
        }
        // Trying a wrong password again on every scan could lock the router.
        if (problem == RouterProblem.WRONG_PASSWORD) mutableState.update { if (it.address == address) it.copy(signedIn = false) else it }
        return devices
    }

    suspend fun unblock(device: BlockedDevice) = change(device.mac) { router ->
        router.setBlocked(device.mac, device.name, false)
        null
    }

    /** A new scan can find another device at the address of a blocked one. */
    fun forgetAddresses() = mutableState.update { it.copy(blockedByIp = emptyMap()) }

    fun dismissProblem() = mutableState.update { it.copy(problem = null) }

    private suspend fun change(key: String, action: (RouterClient) -> BlockedDevice?) {
        val address = mutableState.value.address ?: return
        mutableState.update { it.copy(busy = it.busy + key, problem = null) }
        val problem = attempt {
            val router = connected(address)
            val added = action(router)
            remember(address, router.blocked(), added)
        }
        mutableState.update {
            // A password that stopped working should be asked for again.
            val signedIn = it.signedIn && problem != RouterProblem.WRONG_PASSWORD
            it.copy(busy = it.busy - key, signedIn = signedIn, problem = problem?.let { p -> RouterState.Problem(p, false) })
        }
    }

    private fun connected(address: String): RouterClient {
        val saved = usable(address) ?: throw RouterException(RouterProblem.WRONG_PASSWORD)
        client?.takeIf { System.nanoTime() - signedInAt < SESSION_NANOS }?.let { return it }
        val fresh = RouterClient.detect { http(address) }
        // The password only goes to the kind of router it was saved for.
        if (fresh == null || fresh.brand != saved.brand) throw RouterException(RouterProblem.NOT_SUPPORTED)
        fresh.signIn(saved.user, saved.password)
        client = fresh
        signedInAt = System.nanoTime()
        return fresh
    }

    private fun remember(address: String, blocked: Map<String, String?>, added: BlockedDevice? = null) {
        val known = (store.loadBlocked(address) + listOfNotNull(added)).associate { it.mac to it.name }
        val devices = blocked.map { (mac, name) -> BlockedDevice(mac, known[mac] ?: name) }
        store.saveBlocked(address, devices)
        mutableState.update { if (it.address == address) it.copy(blocked = devices, blockedByIp = it.blockedByIp.filterValues { d -> d.mac in blocked }) else it }
    }

    private suspend fun attempt(action: () -> Unit): RouterProblem? = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                action()
                null
            } catch (e: RouterException) {
                client = null
                e.problem
            } catch (_: org.json.JSONException) {
                client = null
                RouterProblem.NOT_SUPPORTED
            } catch (_: IOException) {
                client = null
                RouterProblem.NO_ANSWER
            }
        }
    }

    private companion object {
        const val SESSION_NANOS = 120_000_000_000L
    }
}
