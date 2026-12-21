package be.amazingpeople.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import be.amazingpeople.core.PulseBuilder;
import be.amazingpeople.core.api.Depth;
import be.amazingpeople.core.api.Endpoint;
import be.amazingpeople.core.api.InBandGuard;
import be.amazingpeople.core.api.Lane;
import be.amazingpeople.core.api.Pulse;
import be.amazingpeople.core.api.PulseListener;
import be.amazingpeople.core.api.Route;
import be.amazingpeople.core.api.RouteHealth;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.api.Status;
import be.amazingpeople.core.api.Topology;
import be.amazingpeople.core.spi.InboundSink;
import be.amazingpeople.core.spi.ProbeLane;
import be.amazingpeople.core.spi.ProbeTransport;
import be.amazingpeople.core.spi.TransportException;
import be.amazingpeople.core.spi.WireMessage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.Timeout.ThreadMode;

/** What the engine guarantees when a transport throws the unexpected or blocks (F-44, F-45). */
@Timeout(value = 10, threadMode = ThreadMode.SEPARATE_THREAD)
class PulseEngineResilienceTest {
  static final RouteId FLOW = new RouteId("flow");
  static final Duration TIMEOUT = Duration.ofMillis(200);
  static final Route IN_BAND = Route.named("flow").from("a")
      .to(Endpoint.queue("biz.q"), "b", Lane.IN_BAND).then(Endpoint.queue("next.q"), "c")
      .timeout(TIMEOUT).latencySlo(TIMEOUT).build();

  final Misbehaving transport = new Misbehaving();
  final List<String> rejected = new CopyOnWriteArrayList<>();

  @AfterEach
  void release() {
    transport.gate.countDown();
  }

  Pulse service(String name, Topology topology) {
    return PulseBuilder.forService(name).topology(topology).transport(transport)
        .signingKey(PulseEngineTest.KEY).localTimeout(TIMEOUT).listener(new PulseListener() {
          @Override
          public void rejected(String reason) {
            rejected.add(reason);
          }
        }).build();
  }

  @Test
  void anUnexpectedExceptionIsAFailedCheckAndTheNextCheckStillRuns() {
    Pulse a = service("a", Topology.of(IN_BAND));
    transport.unexpected = new IllegalStateException("client hiccup");
    RouteHealth broken = a.check(FLOW);
    assertThat(broken.status()).isEqualTo(Status.DEGRADED);
    assertThat(broken.detail()).contains("client hiccup");
    assertThat(a.check(Depth.LOCAL).routes().get(0).detail()).contains("client hiccup");

    transport.unexpected = null;
    assertThat(a.check(FLOW).detail()).contains("no hop answered"); // ran, and was not stuck
  }

  @Test
  void blockedRoutesAreCheckedTogetherNotOneAfterTheOther() {
    List<Route> routes = new ArrayList<>();
    for (int i = 0; i < 8; i++) {
      routes.add(Route.named("r" + i).from("a").to(Endpoint.queue("q" + i), "b")
          .timeout(TIMEOUT).latencySlo(TIMEOUT).build());
    }
    Pulse a = service("a", new Topology(routes));
    transport.blockFor = Duration.ofMillis(500);
    long t0 = System.nanoTime();
    assertThat(a.check(Depth.ROUTES).routes()).hasSize(8);
    assertThat(Duration.ofNanos(System.nanoTime() - t0)).isLessThan(Duration.ofMillis(2000));
  }

  @Test
  void aBlockedBrokerNeverHoldsTheBusinessConsumersThread() {
    Topology topology = Topology.of(IN_BAND);
    service("a", topology).check(FLOW);
    WireMessage probe = Objects.requireNonNull(transport.lastPublished.get());
    InBandGuard guard = service("b", topology).guard("biz.q");
    transport.blockFor = Duration.ofSeconds(5);
    long t0 = System.nanoTime();
    assertThat(guard.intercept(probe.properties())).isTrue();
    assertThat(Duration.ofNanos(System.nanoTime() - t0)).isLessThan(Duration.ofSeconds(1));
  }

  @Test
  void anUnexpectedExceptionWhileRelayingIsCountedAndNeverReachesBusinessCode() throws Exception {
    Topology topology = Topology.of(IN_BAND);
    service("a", topology).check(FLOW);
    WireMessage probe = Objects.requireNonNull(transport.lastPublished.get());
    InBandGuard guard = service("b", topology).guard("biz.q");
    transport.unexpected = new IllegalStateException("client hiccup");
    assertThat(guard.intercept(probe.properties())).isTrue();
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
    while (rejected.size() < 2 && System.nanoTime() < deadline) {
      Thread.sleep(10);
    }
    assertThat(rejected).containsExactly("RECEIPT_FAILED", "FORWARD_FAILED");
  }

  /** Swallows, blocks or throws on every call that would reach the broker. */
  static final class Misbehaving implements ProbeTransport {
    final AtomicReference<@Nullable WireMessage> lastPublished = new AtomicReference<>();
    final CountDownLatch gate = new CountDownLatch(1);
    volatile @Nullable RuntimeException unexpected;
    volatile Duration blockFor = Duration.ZERO;

    private void misbehave() throws TransportException {
      RuntimeException e = unexpected;
      if (e != null) {
        throw e;
      }
      try {
        if (!blockFor.isZero() && !gate.await(blockFor.toMillis(), TimeUnit.MILLISECONDS)) {
          throw new TransportException("blocked");
        }
      } catch (InterruptedException ie) {
        Thread.currentThread().interrupt();
      }
    }

    @Override
    public String replyAddress() {
      return "reply";
    }

    @Override
    public void open(List<ProbeLane> lanes, InboundSink sink) {}

    @Override
    public void verify(Endpoint endpoint) throws TransportException {
      misbehave();
    }

    @Override
    public void verifyConsumed(Endpoint endpoint) throws TransportException {
      misbehave();
    }

    @Override
    public void publish(ProbeLane lane, WireMessage message, Duration ttl) throws TransportException {
      lastPublished.set(message);
      misbehave();
    }

    @Override
    public void reply(String address, WireMessage message) throws TransportException {
      misbehave();
    }

    @Override
    public void close() {}
  }
}
