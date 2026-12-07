package us.tractat.bee.web

import kotlinx.coroutines.CompletableDeferred
import us.tractat.bee.core.DEVICE_APP_ID
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.KeyScheme
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.StoredPersona
import us.tractat.kuilt.identity.platform
import us.tractat.kuilt.session.ActAs
import us.tractat.kuilt.store.IndexedDbDurableStore
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random

/**
 * Where a page keeps its persona: the device key store, `DeviceKeyStore.platform(keysAppId)`, which
 * holds the persona's key, and the IndexedDB [database] its graph is kept in. The two go together:
 * opening a persona store binds every persona whose inception a key in the key store signed.
 */
internal class PersonaHome(val keysAppId: String, val database: String) {
    fun keys(): DeviceKeyStore = DeviceKeyStore.platform(keysAppId)

    companion object {
        /** The page's own: the origin's device key store, the one its claims link always proved, and `bee-personas`. */
        val PAGE: PersonaHome = PersonaHome(DEVICE_APP_ID, "bee-personas")
    }
}

/** The Web Lock every tab of the origin takes to find, or mint, the page's persona. */
internal const val PERSONA_LOCK: String = "bee-persona"

/**
 * The persona this page acts as (bee#302): its person, the same in every tab and every reload of
 * the origin. [keys] is the origin's own `DeviceKeyStore.platform("bee")`, a WebCrypto store in
 * IndexedDB that holds the persona's key, and [store] keeps the persona's graph
 * ([PersonaHome.PAGE]). A claims link opened with [actAs] proves the persona's key and is admitted as
 * the persona.
 */
internal class PagePersona(val keys: DeviceKeyStore, val store: PersonaStore, val persona: StoredPersona) {
    /** Who the page's claims link speaks as. */
    val actAs: ActAs = ActAs.Persona(persona, store)
}

/**
 * The page's persona, minted the first time the origin needs one, with no recovery method: the
 * board's owner passkey follows the two-person test (bee#367).
 *
 * Every tab finds or mints it inside the Web Lock [PERSONA_LOCK], opening the store inside the lock
 * too, so a second tab opened at once finds the first tab's persona rather than minting a second
 * one. A store that holds more than one, from before the lock or from another app on the origin,
 * gives the one whose id sorts first, so every tab picks the same.
 *
 * Null in a page with no secure context: a LAN page over plain `http:` has no WebCrypto, so it can
 * hold no key, acts as no persona and opens no claims link
 * ([#282](https://github.com/tractat-us/bee/issues/282)).
 *
 * @param home where the persona is kept: the page's own, but in a test that stands for a fresh browser.
 */
internal suspend fun pagePersona(secureContext: Boolean, home: PersonaHome = PersonaHome.PAGE): PagePersona? {
    if (!secureContext) return null
    val keys = home.keys()
    return withWebLock(PERSONA_LOCK) {
        val store = openPersonaStore(keys, home.database)
        val persona = store.personas().minByOrNull { it.id.value } ?: store.mint(BrowserCryptoRandom)
        PagePersona(keys, store, persona)
    }
}

/** TODO(kuilt#4164): kuilt opens a persona store only on a `KeyScheme`, which is behind its internal opt-in. */
@OptIn(IdentityInternalApi::class)
internal suspend fun openPersonaStore(keys: DeviceKeyStore, database: String): PersonaStore =
    PersonaStore.open(IndexedDbDurableStore.open(database), keys, KeyScheme.P256)

/** Whether this page runs in a secure context (`https:` or loopback), where WebCrypto exists. */
internal fun isSecureContext(): Boolean = js("window.isSecureContext === true")

/**
 * Runs [block] holding the origin's Web Lock [name], released when [block] ends however it ends.
 *
 * @throws IllegalStateException when the page has no Web Locks, which a secure context always has,
 *   or the request fails.
 */
internal suspend fun <T> withWebLock(name: String, block: suspend () -> T): T {
    val held = CompletableDeferred<JsAny>()
    requestWebLock(
        name,
        onHeld = { release -> if (!held.complete(release)) releaseWebLock(release) },
        onError = { held.completeExceptionally(IllegalStateException("The Web Lock \"$name\" failed: $it")) },
    )
    val release = try {
        held.await()
    } catch (e: CancellationException) {
        // Cancelled first, a lock granted later finds `complete` refused and releases itself in onHeld.
        held.cancel()
        throw e
    }
    try {
        return block()
    } finally {
        releaseWebLock(release)
    }
}

@JsFun(
    """(name, onHeld, onError) => {
        try {
            if (!navigator.locks) { onError('this page has no Web Locks'); return; }
            navigator.locks.request(name, () => new Promise((release) => onHeld(release)))
                .catch((e) => onError(String(e)));
        } catch (e) { onError(String(e)); }
    }""",
)
private external fun requestWebLock(name: String, onHeld: (JsAny) -> Unit, onError: (String) -> Unit)

@JsFun("(release) => { try { release(); } catch (e) {} }")
private external fun releaseWebLock(release: JsAny)

/** A [Random] over the browser's `crypto.getRandomValues`: what kuilt asks a persona's salt to come from. */
private object BrowserCryptoRandom : Random() {
    override fun nextBits(bitCount: Int): Int = cryptoRandomInt().ushr(Int.SIZE_BITS - bitCount) and (-bitCount).shr(Int.SIZE_BITS - 1)
}

@JsFun("() => crypto.getRandomValues(new Int32Array(1))[0]")
private external fun cryptoRandomInt(): Int
