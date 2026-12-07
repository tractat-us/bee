package us.tractat.bee.host

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import us.tractat.bee.core.PairingWire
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
        Reach.Lan -> {
            val lan = network ?: if (config.unencrypted != null) "http://${lanName()}:${host.port}/" else null
            if (lan == null) {
                logger.warn { "This machine has no LAN address to serve TLS on, so no device off it can reach the board. Restart the host once it's on a network." }
            } else {
                // The join link's key admits whoever holds the link, across restarts, until --new-link or --forget-devices.
                val link = "$lan?${PairingWire.KEY_PARAM}=${host.pairing.joinKey.value}"
                logger.info { "On your network: $lan. A device that opens it pairs with a code. Join link, no code: $link" }
            }
        }
        // A hosted board's log goes to the platform's log store: no key goes in it.
        is Reach.Public -> logger.info { "Served at ${reach.url}, behind its proxy. A device that opens it pairs with a code." }
    }
    runBlocking { awaitCancellation() }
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
