package be.amazingpeople.testkit;

import be.amazingpeople.core.api.Endpoint;
import be.amazingpeople.core.api.InBandGuard;
import be.amazingpeople.core.api.ProbeMarker;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.spi.InboundSink;
import be.amazingpeople.core.spi.ProbeLane;
import be.amazingpeople.core.spi.ProbeTransport;
import be.amazingpeople.core.spi.TransportException;
import be.amazingpeople.core.spi.WireMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;

/**
 * An asynchronous in-memory broker with RabbitMQ's consumption semantics where they matter for
 * pulse: queues have competing consumers, streams deliver to every reader, in-band queue messages
 * go to the business consumer. It also keeps <b>ground truth</b> (what business code really saw,
 * which hops really got a probe) so tests can check the SPEC invariants against reality.
 */
public final class InMemoryBroker implements AutoCloseable {

  private final ScheduledExecutorService delivery =
      Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "in-memory-broker");
        t.setDaemon(true);
        return t;
      });
  private final Random random;
  private final Chaos chaos = new Chaos();
  private final Map<String, List<InboundSink>> consumers = new ConcurrentHashMap<>();
  private final Map<String, AtomicInteger> roundRobin = new ConcurrentHashMap<>();
  private static final InBandGuard NO_GUARD = properties -> false;
  private final Map<String, InBandGuard> business = new ConcurrentHashMap<>();
  private final Map<String, AtomicLong> probeDeliveries = new ConcurrentHashMap<>();
  private final AtomicInteger inFlight = new AtomicInteger();
  private final AtomicInteger replies = new AtomicInteger();
  private final AtomicLong businessPublished = new AtomicLong();
  private final AtomicLong businessDelivered = new AtomicLong();
  private final AtomicLong probesSeenByBusiness = new AtomicLong();

  public InMemoryBroker(long seed) {
    this.random = new Random(seed);
  }

  public Chaos chaos() {
    return chaos;
  }

  public ProbeTransport transport(String service) {
    return new Transport("pulse.reply." + service + "." + replies.incrementAndGet());
  }

  /**
   * Simulates the business consumer of an in-band queue. With a guard, it calls the guard first
   * (as SPEC FR-4.4 requires); with {@code null}, business code sees everything.
   */
  public void businessConsumer(String queue, @Nullable InBandGuard guard) {
    business.put(queue, guard == null ? NO_GUARD : guard);
  }

  public void publishBusiness(String queue, Map<String, String> properties) {
    businessPublished.incrementAndGet();
    schedule(() -> deliverToBusiness(queue, properties), Duration.ZERO);
  }

  /** A message carrying the probe marker but nothing else, e.g. from a misconfigured producer. */
  public void publishProbeLikeMessage(String queue) {
    schedule(() -> deliverToBusiness(queue, Map.of(ProbeMarker.PROPERTY, "true")), Duration.ZERO);
  }

  public long businessPublished() {
    return businessPublished.get();
  }

  public long businessDelivered() {
    return businessDelivered.get();
  }

  /** Ground truth for I-SAFE-1: must stay zero whenever guards are in place. */
  public long probesSeenByBusiness() {
    return probesSeenByBusiness.get();
  }

  /** Ground truth for I-SAFE-2: how often a probe of {@code route} was delivered at {@code hop}. */
  public long probeDeliveries(RouteId route, int hop) {
    AtomicLong n = probeDeliveries.get(route.value() + "#" + hop);
    return n == null ? 0 : n.get();
  }

  /** Waits until no delivery is pending (max 5 s). */
  public void awaitQuiet() {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (inFlight.get() > 0 && System.nanoTime() < deadline) {
      Thread.onSpinWait();
    }
  }

  @Override
  public void close() {
    delivery.shutdownNow();
  }

  // ------------------------------------------------------------------ internals

  private void deliverToBusiness(String queue, Map<String, String> properties) {
    InBandGuard guard = business.get(queue);
    if (guard == null || chaos.isUnconsumed(queue)) {
      return; // no consumer yet: a real queue would hold it; for tests, dropping is enough
    }
    if (guard.intercept(properties)) {
      return;
    }
    if (ProbeMarker.isProbe(properties)) {
      probesSeenByBusiness.incrementAndGet();
    } else {
      businessDelivered.incrementAndGet();
    }
  }

  private void route(@Nullable ProbeLane lane, String address, WireMessage message) {
    if (chaos.blackholed(address) || random.nextDouble() < chaos.dropRate()) {
      return;
    }
    int copies = random.nextDouble() < chaos.duplicateRate() ? 2 : 1;
    for (int i = 0; i < copies; i++) {
      long max = chaos.maxDelay().toMillis();
      Duration delay = Duration.ofMillis(max == 0 ? 0 : random.nextLong(max + 1));
      schedule(() -> deliver(lane, address, message), delay);
    }
  }

  private void deliver(@Nullable ProbeLane lane, String address, WireMessage message) {
    countProbe(message);
    if (lane != null && !lane.libraryConsumes()) {
      deliverToBusiness(address, message.properties());
      return;
    }
    List<InboundSink> sinks = consumers.getOrDefault(address, List.of());
    if (sinks.isEmpty()) {
      return; // unroutable
    }
    if (lane != null && lane.endpoint().kind() == Endpoint.Kind.STREAM) {
      sinks.forEach(s -> s.accept(message));
    } else {
      int i = roundRobin.computeIfAbsent(address, a -> new AtomicInteger()).getAndIncrement();
      sinks.get(Math.floorMod(i, sinks.size())).accept(message);
    }
  }

  private void countProbe(WireMessage message) {
    Map<String, String> p = message.properties();
    if ("PROBE".equals(p.get("x-pulse-kind"))) {
      probeDeliveries
          .computeIfAbsent(p.get("x-pulse-route") + "#" + p.get("x-pulse-hop"), k -> new AtomicLong())
          .incrementAndGet();
    }
  }

  private void schedule(Runnable task, Duration delay) {
    inFlight.incrementAndGet();
    delivery.schedule(
        () -> {
          try {
            task.run();
          } finally {
            inFlight.decrementAndGet();
          }
        },
        delay.toMillis(),
        TimeUnit.MILLISECONDS);
  }

  private final class Transport implements ProbeTransport {
    private final String reply;
    private @Nullable InboundSink sink;

    Transport(String reply) {
      this.reply = reply;
    }

    @Override
    public String replyAddress() {
      return reply;
    }

    @Override
    public void open(List<ProbeLane> lanes, InboundSink sink) {
      this.sink = sink;
      consumers.computeIfAbsent(reply, a -> new CopyOnWriteArrayList<>()).add(sink);
      for (ProbeLane lane : lanes) {
        if (lane.libraryConsumes()) {
          consumers.computeIfAbsent(lane.address(), a -> new CopyOnWriteArrayList<>()).add(sink);
        }
      }
    }

    @Override
    public void verify(Endpoint endpoint) throws TransportException {
      if (chaos.isMissing(endpoint.name())) {
        throw new TransportException("endpoint '" + endpoint.name() + "' not found");
      }
    }

    @Override
    public void verifyConsumed(Endpoint endpoint) throws TransportException {
      verify(endpoint);
      if (endpoint.kind() == Endpoint.Kind.QUEUE && chaos.isUnconsumed(endpoint.name())) {
        throw new TransportException("queue '" + endpoint.name() + "' has no consumer");
      }
    }

    @Override
    public void publish(ProbeLane lane, WireMessage message, Duration ttl)
        throws TransportException {
      if (chaos.rejects(lane.address()) || chaos.isMissing(lane.address())) {
        throw new TransportException("publish to '" + lane.address() + "' rejected");
      }
      route(lane, lane.address(), message);
    }

    @Override
    public void reply(String address, WireMessage message) throws TransportException {
      if (chaos.rejects(address)) {
        throw new TransportException("reply to '" + address + "' rejected");
      }
      route(null, address, message);
    }

    @Override
    public void close() {
      InboundSink mine = sink;
      if (mine != null) {
        consumers.values().forEach(list -> list.remove(mine));
      }
    }
  }
}
