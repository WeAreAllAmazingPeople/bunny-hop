package be.amazingpeople.rabbitmq;

import static org.assertj.core.api.Assertions.assertThat;

import com.rabbitmq.client.amqp.Connection;
import com.rabbitmq.client.amqp.Consumer;
import com.rabbitmq.client.amqp.ConsumerBuilder;
import com.rabbitmq.client.amqp.Management;
import com.rabbitmq.client.amqp.Message;
import com.rabbitmq.client.amqp.Publisher;
import be.amazingpeople.core.PulseBuilder;
import be.amazingpeople.core.api.Depth;
import be.amazingpeople.core.api.Endpoint;
import be.amazingpeople.core.api.ExchangeType;
import be.amazingpeople.core.api.FailureReason;
import be.amazingpeople.core.api.Lane;
import be.amazingpeople.core.api.ProbeMarker;
import be.amazingpeople.core.api.Pulse;
import be.amazingpeople.core.api.Route;
import be.amazingpeople.core.api.RouteHealth;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.api.Status;
import be.amazingpeople.core.api.Topology;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The transport against a real RabbitMQ 4 broker. Every test owns uniquely named resources. */
class AmqpProbeTransportIT {
  static final String KEY = "0123456789abcdef0123456789abcdef";
  static final Duration TIMEOUT = Duration.ofSeconds(3);

  RabbitBroker broker;
  Management mgmt;
  final List<AutoCloseable> closeMe = new ArrayList<>();
  final List<String> queues = new ArrayList<>();
  final List<String> exchanges = new ArrayList<>();

  @BeforeEach
  void connect() {
    broker = RabbitBroker.connectOrSkip();
    mgmt = broker.management();
  }

  @AfterEach
  void cleanUp() throws Exception {
    for (AutoCloseable c : closeMe) {
      c.close();
    }
    queues.forEach(q -> silently(() -> mgmt.queueDelete(q)));
    exchanges.forEach(x -> silently(() -> mgmt.exchangeDelete(x)));
    broker.close();
  }

  static void silently(Runnable r) {
    try {
      r.run();
    } catch (RuntimeException ignored) {
      // cleanup
    }
  }

  Pulse start(String service, Topology topology) {
    Connection c = broker.connection(service);
    Pulse p = PulseBuilder.forService(service).topology(topology)
        .transport(new AmqpProbeTransport(c, service, AmqpTransportOptions.defaults()))
        .signingKey(KEY).localTimeout(TIMEOUT).build();
    closeMe.add(0, p);
    return p;
  }

  String queue(String base, Management.QueueType type) {
    String name = RabbitBroker.unique(base);
    mgmt.queue(name).type(type).declare();
    queues.add(name);
    queues.add("pulse.shadow." + name);
    return name;
  }

  String topic(String base) {
    String name = RabbitBroker.unique(base);
    mgmt.exchange(name).type(Management.ExchangeType.TOPIC).declare();
    exchanges.add(name);
    return name;
  }

  /** The business consumer a shadow hop vouches for; returns how many messages it has seen. */
  java.util.concurrent.atomic.AtomicInteger businessConsumer(String queue) {
    var seen = new java.util.concurrent.atomic.AtomicInteger();
    closeMe.add(0, broker.connection("business").consumerBuilder().queue(queue)
        .messageHandler((ctx, msg) -> {
          seen.incrementAndGet();
          ctx.accept();
        }).build());
    return seen;
  }

  static Route.Builder route(String id) {
    return Route.named(RabbitBroker.unique(id).replace('.', '-')).timeout(TIMEOUT)
        .latencySlo(TIMEOUT);
  }

  @Test
  void shadowQueueThroughATopicExchangeIsUpAndNeverTouchesTheBusinessQueue() throws Exception {
    String x = topic("orders.x");
    String q = queue("payments.q", Management.QueueType.QUORUM);
    mgmt.binding().sourceExchange(x).destinationQueue(q).key("order.#").bind();
    Route r = route("flow").from("orders")
        .to(Endpoint.queue(q).via(x, "order.created", ExchangeType.TOPIC), "payments", Lane.SHADOW)
        .build();
    Topology t = Topology.of(r);
    Pulse orders = start("orders", t);
    start("payments", t);
    var business = businessConsumer(q);

    RouteHealth h = orders.check(r.id());

    assertThat(h.status()).as(h.detail()).isEqualTo(Status.UP);
    assertThat(business.get()).as("business consumer untouched").isZero();
    assertThat(mgmt.queueInfo(q).messageCount()).as("business queue untouched").isZero();
  }

  @Test
  void inBandQueueWithGuardRelaysProbesAndPassesBusinessMessages() throws Exception {
    String q = queue("ledger.q", Management.QueueType.QUORUM);
    Route r = route("billing").from("payments")
        .to(Endpoint.queue(q), "ledger", Lane.IN_BAND).build();
    Topology t = Topology.of(r);
    Pulse payments = start("payments", t);
    Pulse ledger = start("ledger", t);
    Connection c = broker.connection("ledger-business");
    List<String> business = new CopyOnWriteArrayList<>();
    CountDownLatch got = new CountDownLatch(1);
    Consumer consumer = c.consumerBuilder().queue(q)
        .messageHandler(ProbeFilters.guarded(ledger.guard(q), (ctx, msg) -> {
          business.add(new String(msg.body(), StandardCharsets.UTF_8));
          ctx.accept();
          got.countDown();
        })).build();
    closeMe.add(0, consumer);

    assertThat(ledger.check(Depth.LOCAL).status()).isEqualTo(Status.UP);
    RouteHealth h = payments.check(r.id());
    Publisher pub = c.publisherBuilder().queue(q).build();
    closeMe.add(0, pub);
    pub.publish(pub.message("invoice-42".getBytes(StandardCharsets.UTF_8)), ctx -> {});

    assertThat(h.status()).as(h.detail()).isEqualTo(Status.UP);
    assertThat(got.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(business).containsExactly("invoice-42"); // I-SAFE-1 on a real broker
  }

  @Test
  void inBandQueueWithoutGuardIsRefusedByTheLocalCheck() {
    String q = queue("ledger.q", Management.QueueType.QUORUM);
    Topology t = Topology.of(route("billing").from("payments")
        .to(Endpoint.queue(q), "ledger", Lane.IN_BAND).build());
    Pulse ledger = start("ledger", t);
    RouteHealth h = ledger.check(Depth.LOCAL).routes().get(0);
    assertThat(h.status()).isEqualTo(Status.DOWN);
    assertThat(h.detail()).contains("IN_BAND_UNGUARDED");
  }

  @Test
  void inBandStreamIsRelayedByTheLibrarysOwnFilteredConsumerAndBusinessConsumersFilterProbesOut()
      throws Exception {
    String s = queue("shipping.s", Management.QueueType.STREAM);
    Route r = route("ship").from("payments")
        .to(Endpoint.stream(s), "shipping", Lane.IN_BAND).build();
    Topology t = Topology.of(r);
    Pulse payments = start("payments", t);
    start("shipping", t);

    Connection c = broker.connection("shipping-business");
    List<String> business = new CopyOnWriteArrayList<>();
    ConsumerBuilder cb = c.consumerBuilder().queue(s).messageHandler((ctx, msg) -> {
      business.add(new String(msg.body(), StandardCharsets.UTF_8));
      ctx.accept();
    });
    Consumer consumer = ProbeFilters.excludeProbes(cb.stream()
        .offset(ConsumerBuilder.StreamOffsetSpecification.FIRST)).builder().build();
    closeMe.add(0, consumer);

    for (int i = 0; i < 3; i++) {
      RouteHealth h = payments.check(r.id());
      assertThat(h.status()).as(h.detail()).isEqualTo(Status.UP);
    }
    Publisher pub = c.publisherBuilder().queue(s).build();
    closeMe.add(0, pub);
    CountDownLatch confirmed = new CountDownLatch(1);
    pub.publish(pub.message("parcel-7".getBytes(StandardCharsets.UTF_8)),
        ctx -> confirmed.countDown());
    assertThat(confirmed.await(5, TimeUnit.SECONDS)).isTrue();

    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (business.isEmpty() && System.nanoTime() < deadline) {
      Thread.sleep(50);
    }
    Thread.sleep(300);
    // the stream holds 3 probes + 1 business message; server-side SQL filter delivers only business
    assertThat(business).containsExactly("parcel-7");

    // control: an unfiltered reader proves the probes really are in the business stream
    List<Boolean> rawIsProbe = new CopyOnWriteArrayList<>();
    Consumer raw = c.consumerBuilder().queue(s).messageHandler((ctx, msg) -> {
      rawIsProbe.add(msg.hasProperty(ProbeMarker.PROPERTY));
      ctx.accept();
    }).stream().offset(ConsumerBuilder.StreamOffsetSpecification.FIRST).builder().build();
    closeMe.add(0, raw);
    deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (rawIsProbe.size() < 4 && System.nanoTime() < deadline) {
      Thread.sleep(50);
    }
    assertThat(rawIsProbe).containsExactly(true, true, true, false);
  }

  @Test
  void shadowStreamLane() {
    String s = queue("audit.s", Management.QueueType.STREAM);
    Route r = route("audit").from("orders").to(Endpoint.stream(s), "audit", Lane.SHADOW).build();
    Topology t = Topology.of(r);
    Pulse orders = start("orders", t);
    start("audit", t);
    RouteHealth h = orders.check(r.id());
    assertThat(h.status()).as(h.detail()).isEqualTo(Status.UP);
  }

  @Test
  void threeHopRouteAcrossQueueAndStreamWithLocalisationWhenTheLastServiceIsGone() {
    String x = topic("orders.x");
    String q = queue("payments.q", Management.QueueType.QUORUM);
    String s = queue("shipping.s", Management.QueueType.STREAM);
    mgmt.binding().sourceExchange(x).destinationQueue(q).key("order.created").bind();
    Route r = route("order-flow").from("orders")
        .to(Endpoint.queue(q).via(x, "order.created", ExchangeType.TOPIC), "payments", Lane.SHADOW)
        .then(Endpoint.stream(s), "shipping", Lane.IN_BAND)
        .timeout(Duration.ofSeconds(2)).latencySlo(Duration.ofSeconds(2)).build();
    Topology t = Topology.of(r);
    Pulse orders = start("orders", t);
    start("payments", t);
    Pulse shipping = start("shipping", t);
    businessConsumer(q);

    assertThat(orders.check(r.id()).status()).isEqualTo(Status.UP);

    shipping.close();
    closeMe.remove(shipping);
    RouteHealth h = orders.check(r.id());
    assertThat(h.status()).isEqualTo(Status.DEGRADED);
    assertThat(h.detail()).contains("hop 1 (" + s + " -> shipping)")
        .contains("last receipt: hop 0 (" + q + " -> payments)");
  }

  /** F-41, F-43: no consumer is not UP; a deleted lane comes back on a later check. */
  @Test
  void aShadowHopNeedsABusinessConsumerAndItsDeletedLaneIsReopened() throws Exception {
    String q = queue("payments.q", Management.QueueType.QUORUM);
    Route r = route("flow").from("orders").to(Endpoint.queue(q), "payments", Lane.SHADOW)
        .timeout(Duration.ofMillis(700)).latencySlo(Duration.ofMillis(700)).build();
    Topology t = Topology.of(r);
    Pulse orders = start("orders", t);
    Pulse payments = start("payments", t);

    assertThat(orders.check(r.id()).status()).isNotEqualTo(Status.UP);
    assertThat(payments.check(Depth.LOCAL).routes().get(0).detail()).contains("has no consumer");
    businessConsumer(q);
    assertThat(orders.check(r.id()).status()).isEqualTo(Status.UP);

    mgmt.queueDelete("pulse.shadow." + q);
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
    Status last;
    do {
      Thread.sleep(100);
      payments.check(Depth.LOCAL); // any check of the owning service reopens its lanes
      last = orders.check(r.id()).status();
    } while (last != Status.UP && System.nanoTime() < deadline);
    assertThat(last).isEqualTo(Status.UP);
    assertThat(mgmt.queueInfo("pulse.shadow." + q).consumerCount()).isOne();
  }

  @Test
  void localCheckDetectsAMissingBusinessQueue() {
    String q = RabbitBroker.unique("ghost.q");
    queues.add("pulse.local.orders." + q);
    Topology t = Topology.of(route("ghost").from("orders").to(Endpoint.queue(q), "x").build());
    Pulse orders = start("orders", t);
    RouteHealth h = orders.check(Depth.LOCAL).routes().get(0);
    assertThat(h.status()).isNotEqualTo(Status.UP);
    assertThat(h.detail()).contains("endpoint unavailable").contains(q);
  }

  @Test
  void publishingThroughAMissingExchangeFailsFast() {
    String q = queue("payments.q", Management.QueueType.QUORUM);
    String missing = RabbitBroker.unique("nope.x");
    Route r = route("flow").from("orders")
        .to(Endpoint.queue(q).via(missing, "k", ExchangeType.DIRECT), "payments", Lane.IN_BAND)
        .build();
    Pulse orders = start("orders", Topology.of(r));
    long t0 = System.nanoTime();
    RouteHealth h = orders.check(r.id());
    assertThat(h.detail()).contains("publish to hop 0");
    assertThat(Duration.ofNanos(System.nanoTime() - t0)).isLessThan(TIMEOUT);
  }

  @Test
  void probesExpireInsteadOfPilingUpInAQueueWithoutConsumer() throws Exception {
    String q = queue("idle.q", Management.QueueType.QUORUM);
    Route r = route("idle").from("orders").to(Endpoint.queue(q), "nobody", Lane.IN_BAND)
        .timeout(Duration.ofMillis(300)).latencySlo(Duration.ofMillis(300)).build();
    Pulse orders = start("orders", Topology.of(r));
    RouteHealth h = orders.check(r.id());
    assertThat(h.status()).isEqualTo(Status.DEGRADED);
    assertThat(h.detail()).contains("no hop answered");
    Thread.sleep(800);
    assertThat(mgmt.queueInfo(q).messageCount()).as("probe TTL = route timeout").isZero();
  }

  @Test
  void theMarkerIsAnApplicationPropertyBusinessCodeCanSee() {
    assertThat(ProbeMarker.PROPERTY).isEqualTo("x-pulse-probe");
    assertThat(ProbeFilters.EXCLUDE_PROBES_SQL).isEqualTo("[x-pulse-probe] IS NULL");
    assertThat(FailureReason.values()).isNotEmpty();
  }
}
