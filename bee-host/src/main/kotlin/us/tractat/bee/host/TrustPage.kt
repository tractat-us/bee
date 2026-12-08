package us.tractat.bee.host

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.userAgent
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import us.tractat.kuilt.websocket.tls.HostTlsIdentity
import java.util.Base64
import java.util.UUID

/**
 * How a browser on another device comes to trust a `--lan` host, once (`docs/architecture/transport.md`
 * § The browser's trust page): the host serves its own CA certificate, and a page that offers the
 * one download the visiting platform takes, with its steps. Three open routes, on a TLS arrival
 * alone, since only a TLS host has a CA: none on loopback, under `--unencrypted` or on a hosted
 * board, where the platform's certificate is trusted already.
 *
 * - [CA_PATH]: the CA certificate, DER, as `application/x-x509-ca-cert`: what macOS, Android,
 *   Windows and Linux import.
 * - [PROFILE_PATH]: an Apple configuration profile whose one `com.apple.security.root` payload
 *   holds that DER, as `application/x-apple-aspen-config`: what an iPhone installs.
 * - [PAGE_PATH]: the page itself.
 *
 * None carries a key or any board state, like the page's own files. bee writes no certificate
 * code (ruling 11): the profile puts kuilt's DER bytes in a template and reads none of them.
 */
fun Route.trustPage(invitation: Invitation, arrivals: ArrivalAddress) {
    get(CA_PATH) {
        val tls = call.servedTls(invitation, arrivals) ?: return@get call.noTrustRoute()
        call.respondBytes(tls.authority.certificate.encoded, ContentType("application", "x-x509-ca-cert"))
    }
    get(PROFILE_PATH) {
        val tls = call.servedTls(invitation, arrivals) ?: return@get call.noTrustRoute()
        call.respondText(profile(tls), ContentType("application", "x-apple-aspen-config"))
    }
    get(PAGE_PATH) {
        call.servedTls(invitation, arrivals) ?: return@get call.noTrustRoute()
        call.respondText(page(Visitor.of(call.request.userAgent())), ContentType.Text.Html)
    }
}

/** Where the host serves its CA certificate, DER. */
const val CA_PATH: String = "/ca.crt"

/** Where the host serves its CA as an Apple configuration profile. */
const val PROFILE_PATH: String = "/ca.mobileconfig"

/** The trust page. */
const val PAGE_PATH: String = "/trust"

/**
 * The platform a visitor's browser runs on, by its User-Agent, and what it downloads: an iPhone
 * takes a profile, every other platform the certificate. An iPad's Safari says it's a Mac, and a
 * Mac's download is the certificate, which it takes as well.
 */
internal enum class Visitor(val download: String, val label: String, val steps: List<String>) {
    IPhone(
        PROFILE_PATH,
        "Download the profile",
        listOf(
            "Tap Download, then Allow.",
            "Open Settings: tap Profile Downloaded, then Install, and enter your passcode.",
            "Go to Settings → General → About → Certificate Trust Settings, and turn this board's CA on.",
        ),
    ),
    Android(
        CA_PATH,
        "Download the certificate",
        listOf(
            "Tap Download.",
            "Open Settings → Security → Encryption & credentials → Install a certificate → CA certificate, and choose the file.",
        ),
    ),
    Mac(
        CA_PATH,
        "Download the certificate",
        listOf(
            "Click Download, and open the file: Keychain Access adds it to your login keychain.",
            "Double-click it there, open Trust, and set When using this certificate to Always Trust.",
        ),
    ),
    Other(
        CA_PATH,
        "Download the certificate",
        listOf(
            "Click Download.",
            "Add it to your system's trusted root certificates, or your browser's own if it keeps one (Firefox does).",
        ),
    ),
    ;

    companion object {
        fun of(userAgent: String?): Visitor {
            val agent = userAgent.orEmpty()
            return when {
                listOf("iPhone", "iPad", "iPod").any { it in agent } -> IPhone
                "Android" in agent -> Android
                "Macintosh" in agent -> Mac
                else -> Other
            }
        }
    }
}

/** The identity a TLS listener served [this] call with, or null when it arrived elsewhere. */
private fun ApplicationCall.servedTls(invitation: Invitation, arrivals: ArrivalAddress): HostTlsIdentity? =
    (invitation as? Invitation.Open)?.tls?.takeIf { arrivals.of(this).scheme == Listener.HTTPS }

private suspend fun ApplicationCall.noTrustRoute() {
    response.header(HttpHeaders.CacheControl, "no-store")
    respond(HttpStatusCode.NotFound, "Only a --lan host's TLS listener has a CA to trust.")
}

/**
 * [tls]'s CA as an Apple configuration profile. Its identifiers and UUIDs derive from the CA's pin,
 * so a second download of the same CA replaces the first profile rather than adding another.
 */
internal fun profile(tls: HostTlsIdentity): String {
    val pin = tls.caPin.encoded
    val der = Base64.getMimeEncoder(LINE, "\n".toByteArray()).encodeToString(tls.authority.certificate.encoded)
    val name = "bee board CA ${pin.take(PIN_SHOWN)}"
    return """
        |<?xml version="1.0" encoding="UTF-8"?>
        |<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
        |<plist version="1.0">
        |<dict>
        |  <key>PayloadContent</key>
        |  <array>
        |    <dict>
        |      <key>PayloadCertificateFileName</key><string>bee-board-ca.cer</string>
        |      <key>PayloadContent</key><data>
        |$der
        |</data>
        |      <key>PayloadDisplayName</key><string>$name</string>
        |      <key>PayloadIdentifier</key><string>$PROFILE_ID.$pin.ca</string>
        |      <key>PayloadType</key><string>com.apple.security.root</string>
        |      <key>PayloadUUID</key><string>${uuidOf("ca:$pin")}</string>
        |      <key>PayloadVersion</key><integer>1</integer>
        |    </dict>
        |  </array>
        |  <key>PayloadDescription</key><string>Lets this device open a bee board over its own HTTPS.</string>
        |  <key>PayloadDisplayName</key><string>$name</string>
        |  <key>PayloadIdentifier</key><string>$PROFILE_ID.$pin</string>
        |  <key>PayloadType</key><string>Configuration</string>
        |  <key>PayloadUUID</key><string>${uuidOf("profile:$pin")}</string>
        |  <key>PayloadVersion</key><integer>1</integer>
        |</dict>
        |</plist>
        |
    """.trimMargin()
}

/** The page for [visitor]: its one download, its steps, then back to the join link. No script. */
internal fun page(visitor: Visitor): String {
    val steps = visitor.steps.joinToString("\n") { "<li>$it</li>" }
    return """
        |<!doctype html>
        |<html lang="en">
        |<head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>Trust this bee board</title></head>
        |<body>
        |<h1>Trust this bee board</h1>
        |<p>This board makes its own HTTPS certificate. Your device trusts it once, and then opens the board with no warning.</p>
        |<p><a id="trust-download" href="${visitor.download}" download>${visitor.label}</a></p>
        |<ol id="trust-steps">
        |$steps
        |</ol>
        |<p>Then open your join link again.</p>
        |</body>
        |</html>
        |
    """.trimMargin()
}

private fun uuidOf(seed: String): UUID = UUID.nameUUIDFromBytes(seed.toByteArray())

private const val PROFILE_ID = "us.tractat.bee.board"
private const val PIN_SHOWN = 8
private const val LINE = 64
