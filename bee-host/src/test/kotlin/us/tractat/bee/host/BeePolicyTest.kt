package us.tractat.bee.host

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.DidKey
import us.tractat.kuilt.identity.GrantScope
import us.tractat.kuilt.identity.GrantSubject
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.raft.NodeId
import us.tractat.kuilt.session.admit.AdmissionPolicy
import us.tractat.kuilt.session.admit.HostAdmission
import us.tractat.kuilt.test.assertAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * [BeePolicy] answers on bee's own [NewcomerTerms], which carry no reach, so a newcomer's pass dies
 * with its connection (`docs/architecture/access.md` § Device keys and passes).
 *
 * The test counts the policy's calls, as kuilt's own returning-admission tests do: that count is the
 * whole difference between a device let back in on its pass (asked once) and a newcomer each time
 * (asked twice). The rooms are real kuilt rooms, one per connection, each asking one shared
 * [HostAdmission], as `KtorRoomHost` does.
 */
class BeePolicyTest {
    /**
     * A device the gate let in with no pass, as a loopback page is, keeps the pass the claims room
     * gave it and dials again under the same key. The second connection's room is another room, so it
     * asks the policy again. Were the pass `AnyRoomOfIssuer`, the room would let it back in unasked.
     */
    @Test
    fun aNewcomersPassIsRefusedOnASecondConnection() = runTest {
        val asked = mutableListOf<DidKey>()
        val policy = BeePolicy()
        val watched = AdmissionPolicy { request -> policy.decide(request).also { asked += request.key } }
        val rig = ClaimsRig(this, admission = HostAdmission(watched, RevocationList.inMemory(), PersonaCache.inMemory(HostIdentity.PERSONA_BOUND)))
        val voter = rig.startVoter()
        val device = InMemoryDeviceKeyStore()
        val key = device.deviceKey().id

        linkedThenDropped(rig, NodeId("page-1"), device)
        val kept = device.grants()
        linkedThenDropped(rig, NodeId("page-2"), device)
        voter.close()

        assertAll(
            { assertEquals(1, kept.size, "rig: the first connection left the device one pass, $kept") },
            { assertTrue(kept.all { it.subject == GrantSubject.Key(key) }, "rig: the pass names the device's key, $kept") },
            { assertIs<GrantScope.Room>(kept.single().scope, "the pass is good in its own room only") },
            { assertEquals(listOf(key, key), asked, "the policy is asked about the device on both connections") },
        )
    }

    /** The host's claims room answers through [BeePolicy], not kuilt's own open policy. */
    @Test
    fun theClaimsRoomAsksBeePolicy() {
        assertIs<BeePolicy>(claimsAdmission(RevocationList.inMemory(), PersonaCache.inMemory(HostIdentity.PERSONA_BOUND)).policy)
    }

    /** A learner proving [device]'s key under [node]: dialled, admitted and caught up, then dropped. */
    private suspend fun TestScope.linkedThenDropped(rig: ClaimsRig, node: NodeId, device: DeviceKeyStore) {
        val job = Job(backgroundScope.coroutineContext[Job])
        val client = rig.client(node, CoroutineScope(backgroundScope.coroutineContext + job), device)
        client.table.first { it.appliedIndex > 0 }
        job.cancelAndJoin()
    }
}
