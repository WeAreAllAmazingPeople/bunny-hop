package be.amazingpeople.testkit;

import static org.assertj.core.api.Assertions.assertThat;

import be.amazingpeople.core.PulseBuilder;
import be.amazingpeople.core.api.Endpoint;
import be.amazingpeople.core.api.InBandGuard;
import be.amazingpeople.core.api.Lane;
import be.amazingpeople.core.api.Pulse;
import be.amazingpeople.core.api.Route;
import be.amazingpeople.core.api.RouteHealth;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.api.Status;
import be.amazingpeople.core.api.Topology;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Executable versions of the TLA+ invariants (SPEC section 6), checked on random topologies under
 * random chaos. Every seed is reproducible: a failure prints its seed.
 */
class ChaosPropertyTest {
  static final String KEY = "0123456789abcdef0123456789abcdef";
  static final String WRONG_KEY = "ffffffffffffffffffffffffffffffff";
  static final RouteId R = new RouteId("random-route");

  static Stream<Long> seeds() {
    return Stream.iterate(1L, s -> s + 1).limit(Long.getLong("pulse.seeds", 40));
  }

  /** A random route of 1..4 hops over queues and streams, shadow and in-band. */
  record World(InMemoryBroker broker, Topology topology, List<Pulse> services,
      List<String> endpoints, Random random) implements AutoCloseable {

    static World random(long seed, String keyForRelays) {
      Random rnd = new Random(seed);
      int hops = 1 + rnd.nextInt(4);
      Route.Builder b = Route.named(R.value()).from("s0")
          .timeout(Duration.ofMillis(400)).latencySlo(Duration.ofMillis(400));
      List<String> endpoints = new ArrayList<>();
      for (int i = 1; i <= hops; i++) {
        boolean stream = rnd.nextBoolean();
        String name = "e" + i + (stream ? ".s" : ".q");
        endpoints.add(name);
        b.to(stream ? Endpoint.stream(name) : Endpoint.queue(name), "s" + i,
            rnd.nextBoolean() ? Lane.SHADOW : Lane.IN_BAND);
      }
      Topology topology = Topology.of(b.build());
      InMemoryBroker broker = new InMemoryBroker(seed);
      List<Pulse> services = new ArrayList<>();
      for (int i = 0; i <= hops; i++) {
        String name = "s" + i;
        Pulse p = PulseBuilder.forService(name).topology(topology)
            .transport(broker.transport(name)).signingKey(i == 0 ? KEY : keyForRelays)
            .failureThreshold(2).build();
        services.add(p);
        for (Endpoint e : topology.inBandQueuesConsumedBy(name)) {
          InBandGuard guard = p.guard(e.name());
          broker.businessConsumer(e.name(), guard);
        }
      }
      return new World(broker, topology, services, endpoints, rnd);
    }

    Pulse origin() {
      return services.get(0);
    }

    void businessTraffic() {
      for (String e : endpoints) {
        if (e.endsWith(".q") && topology.inBandQueuesConsumedBy("s" + e.charAt(1)).size() > 0) {
          broker.publishBusiness(e, Map.of("business", "yes"));
        }
      }
    }

    @Override
    public void close() {
      services.forEach(Pulse::close);
      broker.close();
    }
  }

  @ParameterizedTest(name = "seed {0}")
  @MethodSource("seeds")
  void noBusinessContaminationAndNoFalseUpUnderAnyChaos(long seed) {
    try (World w = World.random(seed, KEY)) {
      w.broker().chaos().dropRate(w.random().nextDouble() * 0.5)
          .duplicateRate(w.random().nextDouble() * 0.5)
          .maxDelay(Duration.ofMillis(w.random().nextInt(150)));
      for (int round = 0; round < 3; round++) {
        w.businessTraffic();
        int last = w.endpoints().size() - 1;
        long before = w.broker().probeDeliveries(R, last);
        RouteHealth h = w.origin().check(R);
        if (h.status() == Status.UP) {
          // I-SAFE-2: UP is backed by ground truth: the probe really reached the last relay
          assertThat(w.broker().probeDeliveries(R, last)).as("seed %d", seed).isGreaterThan(before);
        }
      }
      w.broker().awaitQuiet();
      // I-SAFE-1
      assertThat(w.broker().probesSeenByBusiness()).as("seed %d", seed).isZero();
      // NFR-2: business traffic is untouched (chaos only hits pulse traffic here)
      assertThat(w.broker().businessDelivered()).as("seed %d business lost", seed)
          .isEqualTo(w.broker().businessPublished());
    }
  }

  @ParameterizedTest(name = "seed {0}")
  @MethodSource("seeds")
  void eventuallyUpWhenTheNetworkIsReliableEvenWithDuplicatesAndReordering(long seed) {
    try (World w = World.random(seed, KEY)) {
      w.broker().chaos().duplicateRate(0.5).maxDelay(Duration.ofMillis(60)); // no loss
      assertThat(w.origin().check(R).status()).as("seed %d", seed).isEqualTo(Status.UP);
    }
  }

  @ParameterizedTest(name = "seed {0}")
  @MethodSource("seeds")
  void eventuallyDownAndLocalisedWhenAHopIsPermanentlyBroken(long seed) {
    try (World w = World.random(seed, KEY)) {
      int broken = w.random().nextInt(w.endpoints().size());
      w.broker().chaos().blackholeEndpoint(w.endpoints().get(broken));
      w.origin().check(R);
      RouteHealth h = w.origin().check(R);
      assertThat(h.status()).as("seed %d", seed).isEqualTo(Status.DOWN);
      assertThat(h.detail()).as("seed %d", seed).contains("hop " + broken + " (");
    }
  }

  /** F-41: "no false UP" used to look only at the probe's own path, never at the business path. */
  @ParameterizedTest(name = "seed {0}")
  @MethodSource("seeds")
  void neverUpWhenTheBusinessPathIsBrokenOnAnyLane(long seed) {
    try (World w = World.random(seed, KEY)) {
      String broken = w.endpoints().get(w.random().nextInt(w.endpoints().size()));
      if (broken.endsWith(".q") && w.random().nextBoolean()) {
        w.broker().chaos().withoutBusinessConsumer(broken);
      } else {
        w.broker().chaos().missing(broken);
      }
      assertThat(w.origin().check(R).status()).as("seed %d, %s", seed, broken)
          .isNotEqualTo(Status.UP);
      w.broker().chaos().heal();
      assertThat(w.origin().check(R).status()).as("seed %d healed", seed).isEqualTo(Status.UP);
    }
  }

  @ParameterizedTest(name = "seed {0}")
  @MethodSource("seeds")
  void relaysWithTheWrongKeyCanNeverMakeARouteUp(long seed) {
    try (World w = World.random(seed, WRONG_KEY)) {
      w.broker().chaos().duplicateRate(0.3);
      assertThat(w.origin().check(R).status()).as("seed %d", seed).isNotEqualTo(Status.UP);
    }
  }
}
