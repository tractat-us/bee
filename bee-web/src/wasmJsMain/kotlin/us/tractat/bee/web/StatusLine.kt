package us.tractat.bee.web

import us.tractat.bee.core.PairingWire
import us.tractat.bee.core.PeerIdentity

/**
 * What the bar's `#status` says: short [text] that never pushes the bar off a screen, and the
 * last failure's [detail] for its tooltip and the log only. In a browser a socket's failure
 * message is often a serialized JS event, which is no sentence for a person; and it may name the
 * socket's URL, so any key in it is cut out.
 */
internal data class StatusLine(val text: String, val detail: String) {
    companion object {
        private val KEY = Regex("([?&]${PairingWire.KEY_PARAM}=)[^&\\s\"'\\\\]*")

        /**
         * The line for a page that is [online] or not, as [actor], after [failure] if any. An
         * [unencrypted] page, plain HTTP off loopback under `--unencrypted`, says so while online
         * (`docs/architecture/transport.md` § The escape hatch).
         */
        fun of(online: Boolean, actor: PeerIdentity, failure: Throwable?, unencrypted: Boolean): StatusLine = when {
            online -> StatusLine("online as ${actor.name}${if (unencrypted) ", unencrypted" else ""}", "")
            failure != null -> StatusLine("offline — reconnecting…", withoutKey(failure.message ?: failure::class.simpleName.orEmpty()))
            else -> StatusLine("offline", "")
        }

        private fun withoutKey(text: String): String = KEY.replace(text, "$1…")
    }
}
