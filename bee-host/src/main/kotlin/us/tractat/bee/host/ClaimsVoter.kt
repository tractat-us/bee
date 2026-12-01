package us.tractat.bee.host

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import us.tractat.bee.core.ClaimCommand
import us.tractat.bee.core.ClaimTable
import us.tractat.bee.core.DepartReason
import us.tractat.bee.core.PeerIdentity
import us.tractat.bee.core.PeerKind
import us.tractat.bee.core.asMonotonicMillis
import us.tractat.kuilt.cluster.ServerCluster
import us.tractat.kuilt.cluster.serverCluster
import us.tractat.kuilt.raft.ClusterConfig
import us.tractat.kuilt.raft.DurableStoreRaftStorage
import us.tractat.kuilt.raft.NodeId
import us.tractat.kuilt.raft.RaftConfig
import us.tractat.kuilt.raft.RaftNode
import us.tractat.kuilt.session.RoomHost
import us.tractat.kuilt.store.DurableStore
import us.tractat.kuilt.store.FileChannelDurableStore
import java.io.File
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource

private val log = KotlinLogging.logger("us.tractat.bee.host.ClaimsVoter")

/** Where the host publishes each committed claim table: the board's claims mirror (Task 7). */
fun interface ClaimMirror {
    suspend fun publish(table: ClaimTable)
}

/**
 * The host's single Raft voter for claims, over durable storage. In v1 it is the whole voter set,
 * so it is a sequencer, not consensus: a claim commits once this voter appends it.
 *
 * Invariant: the voter never claims. Its only proposal is [depart]; every claim comes from a
 * learner. It folds the committed log from index 1 on every boot and publishes each table to the
 * [ClaimMirror], so the mirror is rebuilt after a restart.
 */
class ClaimsVoter private constructor(
    private val cluster: ServerCluster,
    private val node: RaftNode,
    private val tableState: MutableStateFlow<ClaimTable>,
    private val relay: Job,
    private val job: Job,
) {
    val table: StateFlow<ClaimTable> = tableState.asStateFlow()

    /** The voter's live cluster configuration: which learners it replicates to. */
    internal val membership: StateFlow<ClusterConfig> get() = node.membership

    /**
     * Retires agent [identity] through the log: its claims are orphaned and its later commands
     * rejected. Only agents depart (spec §6.4): a person's tabs come and go without retiring them.
     */
    suspend fun depart(identity: PeerIdentity, reason: DepartReason) {
        require(identity.kind == PeerKind.Agent) { "only agents depart, not $identity" }
        node.propose(ClaimCommand.encode(ClaimCommand.Depart(identity, reason)))
    }

    /**
     * Stops the voter and its relay, and returns only once nothing of theirs still runs: no Raft
     * append, no fold, no mirror publish (bee#151). The store stays as it is, for the next boot,
     * and is free for whoever takes the data dir next the moment this returns.
     */
    suspend fun close() {
        // The relay first: its learners' teardown evicts them from the cluster's overlay, which
        // throws once `cluster.close()` has closed the overlay's Quilter.
        relay.cancelAndJoin()
        // `cluster.close()` only cancels the cluster's scope; it doesn't wait for it. The node's
        // actor may be inside a store write then, which cancellation can't interrupt (a file write
        // holds its thread). The cluster's scope is a child of [job], so joining [job] waits for it
        // (tractat-us/kuilt#3160 asks for a close that joins). Joining [job] also waits out the fold.
        cluster.close()
        job.cancelAndJoin()
    }

    companion object {
        /** The voter's node id. Learners name it as the cluster's one voter. */
        val HOST_NODE: NodeId = NodeId("bee-host")

        /**
         * How long a learner may stay disconnected before the voter drops it from the config.
         *
         * Every page load, bridge and `/clear` dials under a fresh [NodeId], so without removal the
         * learner set grows with every connection the host has ever seen, and the voter replicates
         * to all of them. Removal costs nothing a claim depends on: the table holds claims by
         * [PeerIdentity], not by [NodeId], and a learner that returns after the grace is admitted
         * again and catches up.
         *
         * 30 s is the spec's heartbeat reconnect window (§6.4), the point at which bee already treats
         * a lost link as gone. It is well over a reconnect: `clusterClient` re-joins at once on a
         * tear, and the board link's redial tops out at a 5 s backoff plus a 5 s dial timeout.
         */
        val LEARNER_GRACE: Duration = 30.seconds

        /** Starts the voter over a [FileChannelDurableStore] in [storeDir]. */
        suspend fun start(
            scope: CoroutineScope,
            host: RoomHost,
            storeDir: File,
            raftConfig: RaftConfig,
            mirror: ClaimMirror,
            clock: () -> Instant,
            timeSource: TimeSource,
            random: Random,
        ): ClaimsVoter = start(scope, host, FileChannelDurableStore(storeDir.apply { mkdirs() }), raftConfig, mirror, clock, timeSource, random)

        /**
         * Starts the voter over any [store]; tests pass an `InMemoryDurableStore`.
         *
         * @param timeSource the monotonic time the cluster's overlay directory replicator reads for
         *   its peer eviction: [TimeSource.Monotonic] in production, the test scheduler's under
         *   virtual time. kuilt throws if a test leaves it on real time (tractat-us/kuilt#3889).
         * @param random the RNG that replicator draws its anti-entropy peer from: seeded in a test.
         */
        @Suppress("LongParameterList")
        suspend fun start(
            scope: CoroutineScope,
            host: RoomHost,
            store: DurableStore,
            raftConfig: RaftConfig,
            mirror: ClaimMirror,
            clock: () -> Instant,
            timeSource: TimeSource,
            random: Random,
        ): ClaimsVoter {
            val booted = clock()
            val storage = DurableStoreRaftStorage.open(store)
            val job = Job(scope.coroutineContext[Job])
            val voterScope = CoroutineScope(scope.coroutineContext + job)
            val cluster = voterScope.serverCluster(
                host,
                voterIds = listOf(HOST_NODE),
                raftConfig,
                learnerGrace = LEARNER_GRACE,
                replicationClock = timeSource.asMonotonicMillis(),
                replicationRandom = random,
                storageFactory = { storage },
            )
            val node = cluster.voterNodes.getValue(HOST_NODE)
            val tableState = MutableStateFlow(ClaimTable.EMPTY)
            // committedFrom(1) replays the durable log, then tails: the re-fold on boot.
            voterScope.launch(start = CoroutineStart.UNDISPATCHED) {
                node.committedFrom(1).collect { committed ->
                    val next = tableState.value.fold(committed)
                    tableState.value = next
                    mirror.publish(next)
                }
            }
            cluster.awaitLeader()
            val relay = voterScope.launch { cluster.start() }
            log.info { "claims voter up after ${clock() - booted}, log committed through ${node.commitIndex.value}" }
            return ClaimsVoter(cluster, node, tableState, relay, job)
        }
    }
}
