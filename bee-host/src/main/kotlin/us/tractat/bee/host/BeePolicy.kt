package us.tractat.bee.host

import us.tractat.kuilt.session.admit.AdmissionDecision
import us.tractat.kuilt.session.admit.AdmissionPolicy
import us.tractat.kuilt.session.admit.AdmissionRequest
import us.tractat.kuilt.session.admit.GrantReach
import us.tractat.kuilt.session.admit.GrantTerms
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/**
 * What bee promises a newcomer to its claims room: how long its pass back lasts, and nothing about
 * where. It has no reach, so every pass it stands for is on [GrantReach.ThisRoom]: `KtorRoomHost`
 * makes each connection a room of its own, so such a pass dies with its connection.
 *
 * A pass that outlives its link is issued only for a reason a person gave (`docs/architecture/access.md`
 * § Device keys and passes), never by the room's admission. [grant] is the only place bee builds
 * kuilt's [GrantTerms], so no newcomer gets a [GrantReach.AnyRoomOfIssuer] pass.
 *
 * @property readmitFor how long after its last contact the device may come back on its pass. Since
 *   no later connection is the room the pass names, it only paces the room's renewals.
 */
@JvmInline
value class NewcomerTerms(val readmitFor: Duration) {
    /** kuilt's terms for this promise: always [GrantReach.ThisRoom]. */
    internal val grant: GrantTerms get() = GrantTerms(readmitFor, GrantReach.ThisRoom)

    companion object {
        /** An hour, as kuilt's `AdmissionPolicy.open()` gives. */
        val DEFAULT: NewcomerTerms = NewcomerTerms(1.hours)
    }
}

/**
 * Who the claims room lets in: every newcomer that reaches it, on [terms]. The [SocketGate] has
 * already decided, before the upgrade, so this admits everyone it is asked about. It answers bee's
 * own [NewcomerTerms], so a newcomer's pass is good in its own connection's room and no other: a
 * second connection is a newcomer again, asked about afresh.
 *
 * A device coming back on a good `AnyRoomOfIssuer` pass is let in by kuilt without asking this.
 * kuilt's admission request already carries the link's principal (tractat-us/kuilt#3750), but
 * [mountEndpoints]' `KtorRoomHost` passes no `principalExtractor`, so it is always null. Once it
 * does, this refuses a newcomer whose proven key isn't the one the gate saw.
 */
class BeePolicy(terms: NewcomerTerms = NewcomerTerms.DEFAULT) : AdmissionPolicy {
    private val admit = AdmissionDecision.Admit(terms.grant)

    override suspend fun decide(request: AdmissionRequest): AdmissionDecision = admit

    override fun toString(): String = "BeePolicy(readmitFor=${admit.grant.readmitFor})"
}
