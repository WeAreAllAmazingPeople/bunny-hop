package be.amazingpeople.rabbitmq;

import com.rabbitmq.client.amqp.AmqpException;
import com.rabbitmq.client.amqp.Connection;
import com.rabbitmq.client.amqp.Consumer;
import com.rabbitmq.client.amqp.ConsumerBuilder;
import com.rabbitmq.client.amqp.Management;
import com.rabbitmq.client.amqp.Message;
import com.rabbitmq.client.amqp.Publisher;
import com.rabbitmq.client.amqp.Resource;
import be.amazingpeople.core.api.Endpoint;
import be.amazingpeople.core.api.ProbeMarker;
import be.amazingpeople.core.spi.InboundSink;
import be.amazingpeople.core.spi.ProbeLane;
import be.amazingpeople.core.spi.ProbeTransport;
import be.amazingpeople.core.spi.TransportException;
import be.amazingpeople.core.spi.WireMessage;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link ProbeTransport} over the RabbitMQ AMQP 1.0 Java client. Uses a connection it does not
 * own (the application's), one anonymous publisher with per-message addresses, and declares only
 * probe lanes ({@code pulse.*}) — never business resources.
 *
 * <p>Publishing runs on the transport's own thread, so a caller waits at most the publish timeout
 * even when the client's publish call itself blocks (broker flow control, resource alarm; F-36).
 * At most that one thread is ever stuck, and a probe whose caller gave up is never sent later.
 */
public final class AmqpProbeTransport implements ProbeTransport {
  static final String STREAM_FILTER_ANNOTATION = "x-stream-filter-value";
  private static final Logger LOG = LoggerFactory.getLogger(AmqpProbeTransport.class);

  private final Connection connection;
  private final AmqpTransportOptions options;
  private final String reply;
  private final Management management;
  private final Publisher publisher;
  private final ExecutorService publishing;
  private final Set<String> declared = ConcurrentHashMap.newKeySet();
  private final Map<String, Runnable> waitingToConsume = new ConcurrentHashMap<>();
  private final ReentrantLock opening = new ReentrantLock();
  private volatile boolean closed;
  private final List<Consumer> consumers = new CopyOnWriteArrayList<>();
  private volatile @Nullable InboundSink sink;

  public AmqpProbeTransport(Connection connection, String service, AmqpTransportOptions options) {
    this.connection = connection;
    this.options = options;
    this.reply = "pulse.reply." + service + "." + UUID.randomUUID().toString().substring(0, 8);
    this.management = connection.management();
    this.publisher = connection.publisherBuilder().publishTimeout(options.publishTimeout()).build();
    this.publishing = Executors.newSingleThreadExecutor(task -> {
      Thread t = new Thread(task, "pulse-publish-" + service);
      t.setDaemon(true);
      return t;
    });
  }

  @Override
  public String replyAddress() {
    return reply;
  }

  @Override
  public void open(List<ProbeLane> lanes, InboundSink sink) {
    this.sink = sink;
    openReplyQueue();
    for (ProbeLane lane : lanes) {
      if (lane.libraryConsumes()) {
        waitingToConsume.put(lane.address(), () -> openLane(lane));
      }
    }
    startWaitingConsumers();
  }

  private void openReplyQueue() {
    management.queue(reply).type(Management.QueueType.CLASSIC).exclusive(true).autoDelete(true)
        .declare();
    consumers.add(connection.consumerBuilder().queue(reply).messageHandler(this::handle)
        .listeners(reopenWhenClosed(reply, this::openReplyQueue)).build());
  }

  private void openLane(ProbeLane lane) {
    declare(lane);
    consumers.add(consumer(lane));
  }

  /**
   * The client recovers lost connections itself; a consumer that ends up CLOSED is gone for good,
   * typically because its queue was deleted. The next check declares and consumes it again (F-43).
   */
  private Resource.StateListener reopenWhenClosed(String address, Runnable opener) {
    return context -> {
      if (context.currentState() == Resource.State.CLOSED && !closed) {
        consumers.remove(context.resource());
        declared.remove(address);
        waitingToConsume.put(address, opener);
      }
    };
  }

  /**
   * Lanes whose declaration failed (e.g. the business exchange is declared later by the app) or
   * whose consumer was closed are retried on every check, so a service heals without restart.
   */
  private void startWaitingConsumers() {
    if (waitingToConsume.isEmpty()) {
      return;
    }
    opening.lock(); // concurrent checks must not open one lane twice
    try {
      for (String address : List.copyOf(waitingToConsume.keySet())) {
        Runnable opener = waitingToConsume.remove(address);
        if (opener == null) {
          continue;
        }
        try {
          opener.run();
        } catch (AmqpException e) {
          waitingToConsume.put(address, opener);
          LOG.warn("pulse lane {} not ready yet: {}", address, e.getMessage());
        }
      }
    } finally {
      opening.unlock();
    }
  }

  private Consumer consumer(ProbeLane lane) {
    ConsumerBuilder builder =
        connection.consumerBuilder().queue(lane.address()).messageHandler(this::handle)
            .listeners(reopenWhenClosed(lane.address(), () -> openLane(lane)));
    if (lane.endpoint().kind() == Endpoint.Kind.STREAM) {
      ConsumerBuilder.StreamOptions stream =
          builder.stream().offset(ConsumerBuilder.StreamOffsetSpecification.NEXT);
      if (lane.mode() == ProbeLane.Mode.IN_BAND) {
        // read only probes from a business stream: Bloom pre-filter + exact property filter
        stream = stream.filterValues(ProbeMarker.STREAM_FILTER_VALUE)
            .filter().property(ProbeMarker.PROPERTY, "true").stream();
      }
      builder = stream.builder();
    }
    return builder.build();
  }

  /** Declares a probe lane (never a business resource). Idempotent per address. */
  private void declare(ProbeLane lane) {
    if (lane.mode() == ProbeLane.Mode.IN_BAND || declared.contains(lane.address())) {
      return;
    }
    if (lane.endpoint().kind() == Endpoint.Kind.STREAM) {
      management.queue(lane.address()).type(Management.QueueType.STREAM)
          .maxLengthBytes(options.laneStreamMaxBytes()).declare();
    } else {
      management.queue(lane.address()).type(options.laneQueueType())
          .maxLength(options.laneMaxLength())
          .overflowStrategy(Management.OverflowStrategy.DROP_HEAD).declare();
    }
    String exchange = lane.exchange();
    String key = lane.routingKey();
    if (exchange != null && key != null) {
      management.binding().sourceExchange(exchange).destinationQueue(lane.address()).key(key)
          .bind();
    }
    declared.add(lane.address());
  }

  private void handle(Consumer.Context context, Message message) {
    try {
      InboundSink s = sink;
      if (s != null) {
        Map<String, String> properties = new HashMap<>();
        ProbeFilters.applicationProperties(message).forEach((k, v) -> properties.put(k, v.toString()));
        s.accept(new WireMessage(properties));
      }
    } finally {
      context.accept(); // probes are never requeued: no poison loops, ever
    }
  }

  @Override
  public void verify(Endpoint endpoint) throws TransportException {
    inspect(endpoint);
  }

  @Override
  public void verifyConsumed(Endpoint endpoint) throws TransportException {
    int attached = inspect(endpoint).consumerCount();
    if (endpoint.kind() == Endpoint.Kind.QUEUE && attached == 0) {
      throw new TransportException("queue '" + endpoint.name() + "' has no consumer");
    }
  }

  private Management.QueueInfo inspect(Endpoint endpoint) throws TransportException {
    startWaitingConsumers();
    try {
      return management.queueInfo(endpoint.name());
    } catch (AmqpException.AmqpEntityDoesNotExistException e) {
      throw new TransportException(kind(endpoint) + " '" + endpoint.name() + "' not found", e);
    } catch (AmqpException e) {
      throw new TransportException("cannot inspect '" + endpoint.name() + "': " + e.getMessage(), e);
    }
  }

  @Override
  public void publish(ProbeLane lane, WireMessage wire, Duration ttl) throws TransportException {
    startWaitingConsumers();
    try {
      declare(lane);
    } catch (AmqpException e) {
      throw new TransportException("cannot declare lane '" + lane.address() + "': " + e.getMessage(), e);
    }
    Message message = message(wire);
    if (lane.endpoint().kind() == Endpoint.Kind.STREAM) {
      message.annotation(STREAM_FILTER_ANNOTATION, ProbeMarker.STREAM_FILTER_VALUE);
    } else {
      message.ttl(ttl); // Constitution I.3: a probe dies with its route timeout
    }
    String exchange = lane.exchange();
    String key = lane.routingKey();
    Message addressed =
        exchange != null && key != null
            ? message.toAddress().exchange(exchange).key(key).message()
            : message.toAddress().queue(lane.address()).message();
    try {
      send(addressed, lane.address());
    } catch (TransportException e) {
      declared.remove(lane.address()); // the lane may have been deleted: declare it again next time
      throw e;
    }
  }

  @Override
  public void reply(String replyAddress, WireMessage wire) throws TransportException {
    Message message = message(wire).ttl(options.replyTtl());
    send(message.toAddress().queue(replyAddress).message(), replyAddress);
  }

  private Message message(WireMessage wire) {
    Message message = publisher.message(new byte[0]).subject(ProbeMarker.SUBJECT);
    wire.properties().forEach(message::property);
    return message;
  }

  private void send(Message message, String destination) throws TransportException {
    Duration timeout = options.publishTimeout();
    CompletableFuture<Publisher.Status> status = new CompletableFuture<>();
    AtomicBoolean handedOver = new AtomicBoolean();
    try {
      publishing.execute(() -> {
        if (status.isDone()) {
          return; // the caller gave up while this waited: never send a stale probe
        }
        try {
          publisher.publish(message, context -> status.complete(context.status()));
          handedOver.set(true);
        } catch (RuntimeException e) {
          status.completeExceptionally(e);
        }
      });
    } catch (RejectedExecutionException e) {
      throw new TransportException("publish to '" + destination + "' refused: transport closed", e);
    }
    try {
      Publisher.Status s = status.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
      if (s != Publisher.Status.ACCEPTED) {
        throw new TransportException("publish to '" + destination + "' was " + s);
      }
    } catch (ExecutionException e) {
      Throwable cause = e.getCause() == null ? e : e.getCause();
      throw new TransportException(
          "publish to '" + destination + "' failed: " + cause.getMessage(), cause);
    } catch (TimeoutException e) {
      status.cancel(false);
      if (!handedOver.get()) {
        throw new TransportException("publish to '" + destination + "' blocked for " + timeout
            + " (broker flow control or a resource alarm?)", e);
      }
      throw new TransportException("publish to '" + destination + "' not confirmed in time", e);
    } catch (InterruptedException e) {
      status.cancel(false);
      Thread.currentThread().interrupt();
      throw new TransportException("interrupted while publishing to '" + destination + "'", e);
    }
  }

  private static String kind(Endpoint endpoint) {
    return endpoint.kind() == Endpoint.Kind.STREAM ? "stream" : "queue";
  }

  @Override
  public void close() {
    closed = true;
    publishing.shutdownNow(); // frees a publish stuck in the client
    for (AutoCloseable c : consumers) {
      quietly(c);
    }
    quietly(publisher);
    quietly(management);
  }

  private static void quietly(AutoCloseable c) {
    try {
      c.close();
    } catch (Exception e) { // NOPMD: closing is best effort
      LOG.debug("closing {} failed", c, e);
    }
  }
}
