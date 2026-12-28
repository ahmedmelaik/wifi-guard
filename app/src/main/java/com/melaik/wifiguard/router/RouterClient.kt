package com.melaik.wifiguard.router

import java.io.IOException

/** A device as the router sees it. */
data class RouterDevice(val mac: String, val ip: String?, val name: String?)

enum class RouterProblem {
    WRONG_PASSWORD,

    /** Too many wrong passwords; the router refuses sign-ins for a while. */
    LOCKED,

    /** The router lets only chosen devices in. Blocking one would mean changing that list. */
    ALLOW_LIST_ON,
    LIST_FULL,

    /** The router took the request, but reading it back did not show the change. */
    NOT_CONFIRMED,
    NOT_SUPPORTED,
    NO_ANSWER,
}

class RouterException(val problem: RouterProblem, cause: Throwable? = null) : IOException(problem.name, cause)

/**
 * Talks to one family of routers through its own settings page.
 *
 * Every implementation reads the current block list before it writes, keeps the entries it finds,
 * and leaves a router alone when its answers do not look the way they should.
 */
abstract class RouterClient(protected val http: RouterHttp) {
    abstract val brand: String

    /** The usual user name, or null when the sign-in page asks only for a password. */
    open val defaultUser: String? = null

    /** Whether the router behind [http] belongs to this family. Needs no password. */
    abstract fun recognises(): Boolean

    abstract fun signIn(user: String, password: String)

    abstract fun devices(): List<RouterDevice>

    /** False when [devices] can also hold devices that have left. */
    open val listsOnlyConnected = true

    /** Blocked MAC addresses, with a name where the router keeps one. */
    abstract fun blocked(): Map<String, String?>

    protected abstract fun changeBlock(mac: String, name: String?, block: Boolean)

    fun setBlocked(mac: String, name: String?, block: Boolean) {
        val normal = mac.uppercase()
        if ((normal in blocked()) == block) return
        changeBlock(normal, name, block)
        // Many routers restart their Wi-Fi now, so the phone can lose them for a while.
        var lastError: IOException? = null
        repeat(CONFIRM_TRIES) {
            try {
                if ((normal in blocked()) == block) return
                lastError = null
            } catch (e: IOException) {
                lastError = e
            }
            Thread.sleep(confirmPauseMs)
        }
        throw RouterException(RouterProblem.NOT_CONFIRMED, lastError)
    }

    internal var confirmPauseMs = 3_000L

    companion object {
        private const val CONFIRM_TRIES = 10

        fun all(http: () -> RouterHttp): List<RouterClient> = listOf(
            ZteUbusClient(http()),
            ZteGoformClient(http()),
            HuaweiClient(http()),
            XiaomiClient(http()),
            AsusClient(http()),
            NetgearClient(http()),
            OpenWrtClient(http()),
        )

        /** Finds the client that fits the router, or null when none does. */
        fun detect(http: () -> RouterHttp): RouterClient? {
            var answered = false
            for (client in all(http)) {
                try {
                    if (client.recognises()) return client
                    answered = true
                } catch (_: org.json.JSONException) {
                    answered = true
                } catch (_: IOException) {
                    // Not this family, or no answer on this address.
                }
            }
            if (!answered) throw RouterException(RouterProblem.NO_ANSWER)
            return null
        }
    }
}
