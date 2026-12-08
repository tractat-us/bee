package us.tractat.bee.host

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.net.Inet6Address
import java.nio.file.Path
import kotlin.system.exitProcess

private val logger = KotlinLogging.logger {}

/** Runs the host: `bee-host [--port <n>] [--data-dir <dir>] [--join-requests-per-hour <n>] [--host-name <name>] [--lan | --public-url <url> [--client-ip-header <name>]] [--new-link] [--forget-devices]`. */
fun main(args: Array<String>) {
    val config = try {
        HostConfig.fromArgs(args.toList(), home = Path.of(System.getProperty("user.home")), environment = System::getenv)
    } catch (refused: IllegalArgumentException) {
        logger.error { refused.message }
        exitProcess(2)
    }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val host = try {
        runBlocking { BeeHost.start(scope, config) }
    } catch (busy: DataDirInUse) {
        logger.error { busy.message }
        exitProcess(1)
    }
    Runtime.getRuntime().addShutdownHook(
        Thread {
            host.close()
            scope.cancel()
        },
    )
    val network = networkUrl(host)
    // bin/bee-up and the e2e scripts read the port from the first URL here.
    logger.info { "bee host on ${servedUrls(host, network)} (data in ${config.dataDir})" }
    when (val reach = config.reach) {
        Reach.Loopback -> {}
        Reach.Lan -> logJoinLinks(host)
        // A hosted board's log goes to the platform's log store: no key goes in it.
        is Reach.Public -> logger.info { "Served at ${reach.url}, behind its proxy. A device that opens it pairs with a code." }
    }
    runBlocking { awaitCancellation() }
}

/**
 * Logs where a device on the network finds the board, and its join links, one a line, which
 * `bin/bee-up` prints. Under TLS they are `https://` with the CA's pin, at the leaf's `.local` name
 * and each address it names; under `--unencrypted`, today's one plain link at the machine's name.
 * The join link's key admits whoever holds the link, across restarts, until `--new-link` or
 * `--forget-devices`.
 */
private fun logJoinLinks(host: BeeHost) {
    val key = host.pairing.joinKey.value
    val links = when (val invitation = host.invitation) {
        is Invitation.Open -> invitation.takeIf { it.hasLinks() }?.links(host.port, key)?.let { listOfNotNull(it.named) + it.numeric }
        is Invitation.Unencrypted -> listOfNotNull(invitation.links(host.port, key).named)
        Invitation.Closed, is Invitation.Public -> emptyList()
    }
    if (links.isNullOrEmpty()) {
        logger.warn { "This machine has no LAN address its certificate names, so no device off it can reach the board. Restart the host once it's on a network." }
        return
    }
    val page = links.first().substringBefore('?')
    logger.info { "On your network: $page. A device that opens it pairs with a code. Join link, no code: ${links.first()}" }
    links.drop(1).forEach { link -> logger.info { "Join link, no code: $link" } }
}

/**
 * Where a `--lan` host serves TLS: `https://` and the first `.local` name its leaf carries, else its
 * first LAN address. Null when the host has no TLS listener: on loopback, under `--unencrypted`, on a
 * hosted board, or with no LAN address.
 */
private fun networkUrl(host: BeeHost): String? {
    val identity = host.listeners.filterIsInstance<Listener.Network>().firstOrNull()?.identity ?: return null
    val name = identity.names.dnsNames.firstOrNull { it.endsWith(".local") }
        ?: identity.names.ipAddresses.first { !it.isLoopbackAddress }.let { if (it is Inet6Address) "[${it.hostAddress}]" else it.hostAddress }
    return "${Listener.HTTPS}://$name:${host.port}/"
}

/** The URLs the host's log line names: its first listener's, then [network]'s, and whether the network is unencrypted. */
private fun servedUrls(host: BeeHost, network: String?): String {
    val first = host.listeners.first()
    val url = "${first.scheme}://${first.bind}:${host.port}/"
    return when {
        network != null -> "$url and $network"
        first is Listener.Unencrypted -> "$url, unencrypted"
        else -> url
    }
}
