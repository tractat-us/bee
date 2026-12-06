package us.tractat.bee.host

import kotlinx.coroutines.runBlocking
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.RevocationList
import kotlin.time.Clock

/** A host's identity held in memory alone: a fresh host key, no revocations, no personas heard. */
fun memoryIdentity(): HostIdentity = HostIdentity(InMemoryDeviceKeyStore(), RevocationList.inMemory(), PersonaCache.inMemory(HostIdentity.PERSONA_BOUND))

/** A host's device proofs held in memory alone: a fresh host key, no revocations, fresh nonces. */
fun memoryProofs(identity: HostIdentity = memoryIdentity()): DeviceProofs =
    runBlocking { DeviceProofs.open(identity, Clock.System) }
