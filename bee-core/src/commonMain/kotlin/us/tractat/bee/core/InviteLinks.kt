package us.tractat.bee.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The host's join link, for the board owner's own page to show as a QR code: the JSON body of
 * `GET` [PATH]. The host answers only a call from this machine, and only when it was started with
 * `--lan`: a page reached over the network already holds a key and doesn't pass it on, and a host
 * on loopback alone has no link a device off the machine could open.
 *
 * @param numeric the link at each IPv4 address the host has on the network, the likeliest first:
 *   what a phone opens, since not every phone resolves `.local` names
 * @param named the link at the host's `.local` name, or a hosted board's public URL; null when a
 *   `--lan` host's certificate names no `.local` name, so a link by name would fail its TLS check
 * @param joins where a device that opens the link can join from: the room's network, or anywhere
 *   for a hosted board (bee#145), which any admitted page may ask, and whose answer is its bare
 *   public URL: the page mints the link it shows ([InviteWire], bee#215)
 */
@Serializable
data class InviteLinks(val numeric: List<String>, val named: String?, val joins: Joins = Joins.OnThisNetwork) {
    init {
        require(numeric.isNotEmpty() || named != null) { "an invite carries at least one link" }
    }

    /** The one link a QR code carries: the first numeric one, else the named one. */
    val primary: String get() = numeric.firstOrNull() ?: checkNotNull(named)

    /** Where a device that opens the link can join from. */
    @Serializable
    enum class Joins {
        /** A `--lan` host: a phone or laptop on the room's network. */
        OnThisNetwork,

        /**
         * A hosted board, behind its public URL: a phone or laptop anywhere. Its link is minted,
         * by `POST` [PATH], when the page's Invite opens ([MintedInvite]).
         */
        Anywhere,
    }

    companion object {
        const val PATH: String = "/invite"
    }
}

/**
 * Why the host refused a page its join link, or an invite: the JSON body of a 403 from
 * [InviteLinks.PATH]. A 403 alone can't tell the page which words to show, and a page whose key the
 * host no longer admits needs other words than a `--lan` page off the host's machine.
 *
 * A page that can't read the body (none, a proxy's own, or a reason it doesn't know) treats the
 * 403 as it did before there was one.
 *
 * @param refused why, in a word the page reads
 * @param why the same in a sentence, for a person reading the answer
 */
@Serializable
data class InviteRefusal(val refused: Reason, val why: String) {
    /** Why the host refused. */
    @Serializable
    enum class Reason {
        /** A hosted board, and the page's key is missing or one the host doesn't admit: never given, or forgotten since. */
        @SerialName("not-admitted")
        NotAdmitted,

        /**
         * A `--lan` host, and the page isn't its owner's own: another device, or a keyed page, even
         * one on the host's machine. Only the owner's page, on that machine and holding no key, is given the link.
         */
        @SerialName("not-the-owners-page")
        NotTheOwnersPage,
    }
}
