package be.amazingpeople.rabbitmq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.rabbitmq.client.amqp.ByteCapacity;
import com.rabbitmq.client.amqp.Connection;
import com.rabbitmq.client.amqp.Management;
import com.rabbitmq.client.amqp.Publisher;
import be.amazingpeople.core.spi.TransportException;
import be.amazingpeople.core.spi.WireMessage;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.Timeout.ThreadMode;

/**
 * F-36: during a broker resource alarm (or any flow control) the RabbitMQ client's publish call
 * itself blocks, and the publish timeout handed to the client never fires. A heartbeat that hangs
 * exactly when the broker is in trouble is worse than none. These tests block publishing
 * deterministically with a stand-in client, which a real memory alarm does not do reliably.
 *
 * <p>The class-level timeout keeps a regression from hanging the build: it fails instead.
 */
@Timeout(value = 5, threadMode = ThreadMode.SEPARATE_THREAD)
class AmqpProbeTransportBlockedPublishTest {
  static final Duration TIMEOUT = Duration.ofMillis(300);
  static final Duration NEVER_HANG = Duration.ofSeconds(3);
  static final WireMessage WIRE = new WireMessage(Map.of("x-pulse-probe", "p1"));

  final BlockingClient client = new BlockingClient();
  final AmqpProbeTransport transport =
      new AmqpProbeTransport(client.connection(), "svc", new AmqpTransportOptions(
          TIMEOUT, Duration.ofSeconds(60), Management.QueueType.QUORUM, 100, ByteCapacity.MB(1)));

  @AfterEach
  void release() {
    client.unblock();
    transport.close();
  }

  @Test
  void aNormalPublishIsConfirmed() throws TransportException {
    transport.reply("pulse.reply.x", WIRE);
    assertThat(client.publishCalls()).isEqualTo(1);
  }

  @Test
  void aBlockedPublishFailsWithinThePublishTimeoutInsteadOfHanging() {
    client.block();
    assertTimeoutPreemptively(NEVER_HANG, () ->
        assertThatThrownBy(() -> transport.reply("pulse.reply.x", WIRE))
            .isInstanceOf(TransportException.class)
            .hasMessageContaining("blocked"));
  }

  @Test
  void whilePublishingIsBlockedEveryFurtherSendFailsInTimeToo() {
    client.block();
    assertTimeoutPreemptively(NEVER_HANG, () -> {
      for (int i = 0; i < 3; i++) {
        assertThatThrownBy(() -> transport.reply("pulse.reply.x", WIRE))
            .isInstanceOf(TransportException.class);
      }
    });
  }

  @Test
  void aProbeThatTimedOutWhileQueuedIsNeverSentLater() throws Exception {
    client.block();
    assertThatThrownBy(() -> transport.reply("pulse.reply.x", WIRE)); // stuck inside publish
    assertThatThrownBy(() -> transport.reply("pulse.reply.x", WIRE)); // queued, gave up
    client.unblock();
    TimeUnit.MILLISECONDS.sleep(200);
    assertThat(client.publishCalls()).as("only the publish that was already stuck").isEqualTo(1);
  }

  @Test
  void closeReturnsEvenWhileAPublishIsStuck() {
    client.block();
    assertThatThrownBy(() -> transport.reply("pulse.reply.x", WIRE));
    assertTimeoutPreemptively(NEVER_HANG, transport::close);
  }

  /**
   * A stand-in for the RabbitMQ AMQP client: every fluent call returns a stand-in again, and
   * {@code publish} either confirms at once or blocks until {@link #unblock()}.
   */
  static final class BlockingClient {
    private volatile CountDownLatch gate = new CountDownLatch(0);
    private final AtomicInteger publishCalls = new AtomicInteger();

    void block() {
      gate = new CountDownLatch(1);
    }

    void unblock() {
      gate.countDown();
    }

    int publishCalls() {
      return publishCalls.get();
    }

    Connection connection() {
      return (Connection) standIn(Connection.class);
    }

    private Object standIn(Class<?> type) {
      return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
          (proxy, method, args) -> answer(proxy, method, args));
    }

    private @Nullable Object answer(Object proxy, Method method, Object @Nullable [] args)
        throws InterruptedException {
      if (method.getDeclaringClass() == Object.class) {
        return switch (method.getName()) {
          case "hashCode" -> System.identityHashCode(proxy);
          case "equals" -> args != null && proxy == args[0];
          default -> "stand-in " + proxy.getClass().getInterfaces()[0].getSimpleName();
        };
      }
      if (method.getName().equals("publish") && args != null && args.length == 2) {
        publishCalls.incrementAndGet();
        gate.await(); // the broker blocks the publishing connection
        Publisher.Callback callback = (Publisher.Callback) args[1];
        callback.handle((Publisher.Context) standIn(Publisher.Context.class));
        return null;
      }
      if (method.getName().equals("status")) {
        return Publisher.Status.ACCEPTED;
      }
      Class<?> type = method.getReturnType();
      if (type == void.class) {
        return null;
      }
      if (type.isInstance(proxy)) {
        return proxy; // fluent builder
      }
      if (type.isInterface()) {
        return standIn(type);
      }
      if (type == boolean.class) {
        return false;
      }
      if (type.isPrimitive()) {
        return java.lang.reflect.Array.get(java.lang.reflect.Array.newInstance(type, 1), 0);
      }
      return null;
    }
  }
}
