package be.amazingpeople.core.internal;

import be.amazingpeople.core.api.Depth;
import be.amazingpeople.core.api.Endpoint;
import be.amazingpeople.core.api.FailureReason;
import be.amazingpeople.core.api.HealthReport;
import be.amazingpeople.core.api.InBandGuard;
import be.amazingpeople.core.api.ProbeMarker;
import be.amazingpeople.core.api.ProbeOutcome;
import be.amazingpeople.core.api.Pulse;
import be.amazingpeople.core.api.PulseListener;
import be.amazingpeople.core.api.Route;
import be.amazingpeople.core.api.RouteHealth;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.api.Topology;
import be.amazingpeople.core.internal.ProbeCodec.Decoded;
import be.amazingpeople.core.internal.ProbeTracker.ReceiptResult;
import be.amazingpeople.core.spi.ProbeLane;
import be.amazingpeople.core.spi.ProbeTransport;
import be.amazingpeople.core.spi.TransportException;
import be.amazingpeople.core.spi.WireMessage;
import java.time.Duration;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * The heartbeat engine of one service instance: origin of its routes, relay of its hops, guard of
 * its in-band queues. Everything broker-specific is behind {@link ProbeTransport}.
 */
public final class PulseEngine implements Pulse {

  private final String self;
  private final ProbeTransport transport;
  private final ProbeCodec codec;
  private final VerdictPolicy policy;
  private final InstantSource clock;
  private final Supplier<UUID> ids;
  private final PulseListener listener;
  private final Executor executor;
  private final ProbeTracker tracker = new ProbeTracker();
  private final SeenSet relayed = new SeenSet(4096);

  /** Every path this service may relay: all routes of the topology plus own local paths. */
  private final Map<RouteId, Path> relayable = new HashMap<>();
  /** Paths whose verdicts this service owns, in display order. */
  private final Map<RouteId, Path> owned = new LinkedHashMap<>();
  private final Map<RouteId, String> originOf = new HashMap<>();
  private final Set<String> inBandQueues = new LinkedHashSet<>();
  private final Set<String> consumedHere = new HashSet<>();
  private final Set<String> guarded = ConcurrentHashMap.newKeySet();
  private final Map<RouteId, RouteHealth> health = new ConcurrentHashMap<>();
  private final Map<RouteId, CompletableFuture<RouteHealth>> inFlight = new ConcurrentHashMap<>();

  public PulseEngine(
      String self,
      Topology topology,
      ProbeTransport transport,
      ProbeCodec codec,
      VerdictPolicy policy,
      Duration localTimeout,
      InstantSource clock,
      Supplier<UUID> ids,
      PulseListener listener,
      Executor executor) {
    this.executor = executor;
    this.self = self;
    this.transport = transport;
    this.codec = codec;
    this.policy = policy;
    this.clock = clock;
    this.ids = ids;
    this.listener = new SafeListener(listener);

    for (Route route : topology.routes()) {
      relayable.put(route.id(), Path.of(route));
      originOf.put(route.id(), route.origin());
    }
    for (Route route : topology.routesOriginatedBy(self)) {
      owned.put(route.id(), Path.of(route));
    }
    for (Endpoint endpoint : topology.endpointsTouchedBy(self)) {
      Path local = Path.local(endpoint, self, localTimeout);
      owned.put(local.id(), local);
      relayable.put(local.id(), local);
      originOf.put(local.id(), self);
    }
    topology.hopsConsumedBy(self).forEach(h -> consumedHere.add(h.endpoint().name()));
    topology.inBandQueuesConsumedBy(self).forEach(e -> inBandQueues.add(e.name()));
  }

  /** Opens the lanes this service consumes. Called once by the builder. */
  public void start() {
    Set<ProbeLane> lanes = new LinkedHashSet<>();
    for (Path path : relayable.values()) {
      for (ProbeLane lane : path.lanes()) {
        if (lane.owner().equals(self) && lane.libraryConsumes()) {
          lanes.add(lane);
        }
      }
    }
    transport.open(List.copyOf(lanes), this::onInbound);
  }

  // ---------------------------------------------------------------- checks

  @Override
  public HealthReport check(Depth depth) {
    List<CompletableFuture<RouteHealth>> running = new ArrayList<>();
    for (Path path : owned.values()) {
      if (path.local() == (depth == Depth.LOCAL)) {
        running.add(launch(path));
      }
    }
    return HealthReport.of(running.stream().map(CompletableFuture::join).toList(), clock.instant());
  }

  @Override
  public RouteHealth check(RouteId route) {
    Path path = owned.get(route);
    if (path == null) {
      String origin = originOf.get(route);
      throw new IllegalArgumentException(
          origin == null
              ? "unknown route " + route
              : "route " + route + " is originated by " + origin + ", not " + self);
    }
    return launch(path).join();
  }

  @Override
  public HealthReport current() {
    List<RouteHealth> all = new ArrayList<>();
    for (RouteId id : owned.keySet()) {
      all.add(health.getOrDefault(id, RouteHealth.unknown(id)));
    }
    return HealthReport.of(all, clock.instant());
  }

  /**
   * At most one probe per path in flight (FR-3.2); concurrent callers share it. Every path runs as
   * its own task, so blocked paths cost one timeout together, not one each (F-45).
   */
  private CompletableFuture<RouteHealth> launch(Path path) {
    CompletableFuture<RouteHealth> mine = new CompletableFuture<>();
    CompletableFuture<RouteHealth> running = inFlight.putIfAbsent(path.id(), mine);
    if (running != null) {
      return running;
    }
    // tracker futures only ever complete normally (success or expiry), never exceptionally
    executor.execute(
        () ->
            probe(path)
                .thenAccept(
                    outcome -> {
                      RouteHealth verdict = record(path, outcome);
                      inFlight.remove(path.id(), mine);
                      mine.complete(verdict);
                    }));
    return mine;
  }

  private CompletableFuture<ProbeOutcome> probe(Path path) {
    if (path.local()) {
      Endpoint endpoint = path.lanes().get(0).endpoint();
      if (inBandQueues.contains(endpoint.name()) && !guarded.contains(endpoint.name())) {
        return CompletableFuture.completedFuture(
            new ProbeOutcome.Failure(FailureReason.IN_BAND_UNGUARDED, -1, endpoint.name()));
      }
      try {
        if (consumedHere.contains(endpoint.name())) {
          transport.verifyConsumed(endpoint);
        } else {
          transport.verify(endpoint);
        }
      } catch (TransportException | RuntimeException e) { // whatever it is, the check must end (F-44)
        return CompletableFuture.completedFuture(
            new ProbeOutcome.Failure(FailureReason.ENDPOINT_UNAVAILABLE, -1, message(e)));
      }
    }
    Envelope probe =
        Envelope.probe(path.id(), ids.get(), self, clock.instant(), transport.replyAddress());
    CompletableFuture<ProbeOutcome> outcome = tracker.register(probe, path.lastHop());
    try {
      transport.publish(path.lanes().get(0), codec.encode(probe), path.timeout());
      listener.probeSent(path.id());
    } catch (TransportException | RuntimeException e) {
      tracker.expire(probe.id(), FailureReason.PUBLISH_FAILED, message(e));
      return outcome;
    }
    CompletableFuture.delayedExecutor(path.timeout().toMillis(), TimeUnit.MILLISECONDS)
        .execute(() -> tracker.expire(probe.id(), FailureReason.TIMEOUT, "timeout"));
    return outcome;
  }

  /** Only one probe per path is in flight, so verdicts of one path are never recorded concurrently. */
  private RouteHealth record(Path path, ProbeOutcome outcome) {
    RouteHealth previous = health.getOrDefault(path.id(), RouteHealth.unknown(path.id()));
    RouteHealth after =
        policy.next(previous, describe(path, outcome), path.slo(), clock.instant());
    if (after.failedAtHop() == RouteHealth.NO_FAILED_HOP) {
      after = after.withDetail(after.detail() + path.notProven());
    }
    health.put(path.id(), after);
    if (previous.status() != after.status()) {
      listener.verdictChanged(previous, after);
    }
    listener.verdict(after);
    return after;
  }

  /** Turns a raw failure into a sentence that says where the route broke (FR-4.3). */
  private static ProbeOutcome describe(Path path, ProbeOutcome outcome) {
    if (!(outcome instanceof ProbeOutcome.Failure f)) {
      return outcome;
    }
    String detail =
        switch (f.reason()) {
          case TIMEOUT -> {
            int next = f.furthestHop() + 1;
            String missing = "no receipt from " + path.describe(next) + " within "
                + path.timeout().toMillis() + " ms";
            yield f.furthestHop() < 0
                ? "no hop answered: " + missing
                : missing + "; last receipt: " + path.describe(f.furthestHop());
          }
          case PUBLISH_FAILED -> "publish to " + path.describe(0) + " failed: " + f.detail();
          case ENDPOINT_UNAVAILABLE -> "endpoint unavailable: " + f.detail();
          case IN_BAND_UNGUARDED ->
              "IN_BAND_UNGUARDED: the business consumer of queue " + f.detail()
                  + " has no probe guard (Pulse#guard)";
        };
    return new ProbeOutcome.Failure(f.reason(), f.furthestHop(), detail);
  }

  private static String message(Exception e) {
    return e instanceof TransportException ? String.valueOf(e.getMessage()) : e.toString();
  }

  // ---------------------------------------------------------------- inbound

  @Override
  public InBandGuard guard(String endpoint) {
    if (!inBandQueues.contains(endpoint)) {
      throw new IllegalArgumentException(
          self + " does not consume " + endpoint + " as an in-band queue");
    }
    guarded.add(endpoint);
    return this::intercept;
  }

  private boolean intercept(Map<String, ? extends @Nullable Object> properties) {
    if (!ProbeMarker.isProbe(properties)) {
      return false;
    }
    Map<String, String> wire = new HashMap<>();
    properties.forEach(
        (k, v) -> {
          if (v != null) {
            wire.put(k, v.toString());
          }
        });
    onInbound(new WireMessage(wire));
    return true; // whatever happened, a marked message never reaches business code
  }

  private void onInbound(WireMessage message) {
    switch (codec.decode(message)) {
      case Decoded.Rejected r -> listener.rejected(r.reason().name());
      case Decoded.Valid v when v.envelope().kind() == Envelope.Kind.RECEIPT -> {
        ReceiptResult result = tracker.onReceipt(v.envelope(), clock.instant());
        if (result != ReceiptResult.ACCEPTED && result != ReceiptResult.COMPLETED) {
          listener.rejected("RECEIPT_" + result.name());
        }
      }
      // Relaying waits for the broker; the calling thread may be a business consumer's (F-45).
      case Decoded.Valid v -> executor.execute(() -> relay(v.envelope()));
    }
  }

  private void relay(Envelope probe) {
    Path path = relayable.get(probe.route());
    if (path == null) {
      listener.rejected("UNKNOWN_ROUTE");
      return;
    }
    if (probe.hop() > path.lastHop() || !path.lanes().get(probe.hop()).owner().equals(self)) {
      listener.rejected("MISROUTED");
      return;
    }
    if (!relayed.add(probe.id() + "#" + probe.hop())) {
      listener.rejected("DUPLICATE");
      return;
    }
    ProbeLane lane = path.lanes().get(probe.hop());
    if (lane.mode() == ProbeLane.Mode.SHADOW) {
      // The probe came through next to the business queue; vouch only for a hop that works (F-41).
      try {
        transport.verifyConsumed(lane.endpoint());
      } catch (TransportException | RuntimeException e) {
        listener.rejected("BUSINESS_PATH_BROKEN");
        return;
      }
    }
    try {
      transport.reply(probe.replyTo(), codec.encode(probe.receipt()));
    } catch (TransportException | RuntimeException e) {
      listener.rejected("RECEIPT_FAILED");
    }
    if (probe.hop() < path.lastHop()) {
      try {
        transport.publish(
            path.lanes().get(probe.hop() + 1), codec.encode(probe.forward()), path.timeout());
      } catch (TransportException | RuntimeException e) {
        listener.rejected("FORWARD_FAILED");
      }
    }
    listener.relayed(probe.route(), probe.hop());
  }

  @Override
  public void close() {
    transport.close();
  }
}
