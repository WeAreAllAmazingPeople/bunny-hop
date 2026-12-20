package be.amazingpeople.rabbitmq;

import com.rabbitmq.client.amqp.Connection;
import com.rabbitmq.client.amqp.Environment;
import com.rabbitmq.client.amqp.Management;
import com.rabbitmq.client.amqp.impl.AmqpEnvironmentBuilder;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assumptions;

/**
 * Access to a real RabbitMQ 4 broker for integration and chaos tests (F-02). Uses {@code
 * PULSE_BROKER_URI} (default {@code amqp://guest:guest@localhost:5672/%2f}); tests are skipped
 * when no broker answers. Chaos operations shell out to {@code rabbitmqctl} ({@code RABBITMQCTL}).
 */
public final class RabbitBroker implements AutoCloseable {
  public static final String URI_ENV = "PULSE_BROKER_URI";
  private static final Duration CTL_TIMEOUT = Duration.ofSeconds(60);

  private final Environment environment;
  private final List<Connection> connections = new ArrayList<>();
  private final Connection admin;

  private RabbitBroker(String uri) {
    this.environment = new AmqpEnvironmentBuilder().connectionSettings().uri(uri)
        .environmentBuilder().build();
    this.admin = connection("admin");
  }

  public static String uri() {
    String uri = System.getenv(URI_ENV);
    return uri == null || uri.isBlank() ? "amqp://guest:guest@localhost:5672/%2f" : uri;
  }

  /** Connects, or skips the calling test if no broker is reachable. */
  public static RabbitBroker connectOrSkip() {
    URI u = URI.create(uri());
    try (Socket s = new Socket()) {
      s.connect(new InetSocketAddress(u.getHost(), u.getPort() < 0 ? 5672 : u.getPort()), 1000);
    } catch (IOException e) {
      Assumptions.abort("no RabbitMQ broker at " + u.getHost() + ": " + e.getMessage());
    }
    return new RabbitBroker(uri());
  }

  public Connection connection(String name) {
    Connection c = environment.connectionBuilder().name(name)
        .recovery().backOffDelayPolicy(com.rabbitmq.client.amqp.BackOffDelayPolicy.fixed(
            Duration.ofMillis(500))).connectionBuilder().build();
    connections.add(c);
    return c;
  }

  public Management management() {
    return admin.management();
  }

  /** A unique suffix so concurrent and repeated test runs never share broker state. */
  public static String unique(String base) {
    return base + "." + UUID.randomUUID().toString().substring(0, 8);
  }

  /**
   * Runs {@code rabbitmqctl} with the given arguments; fails the test if it fails or does not
   * finish within 60 s. Output goes to a file: reading the pipe to its end first would block for
   * good on a hung rabbitmqctl or docker exec, before the timeout is ever checked (F-35).
   */
  public static String ctl(String... args) {
    String ctl = System.getenv().getOrDefault("RABBITMQCTL", "rabbitmqctl");
    List<String> cmd = new ArrayList<>(List.of(ctl));
    cmd.addAll(List.of(args));
    String what = "rabbitmqctl " + String.join(" ", args);
    Path log;
    Process p;
    try {
      log = Files.createTempFile("rabbitmqctl", ".log");
      p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(log.toFile()).start();
    } catch (IOException e) {
      Assumptions.abort("rabbitmqctl not available: " + e.getMessage());
      throw new IllegalStateException(e);
    }
    try {
      boolean finished = p.waitFor(CTL_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
      if (!finished) {
        p.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
      }
      String out = Files.readString(log);
      if (!finished) {
        throw new IllegalStateException(what + " timed out after " + CTL_TIMEOUT + ": " + out);
      }
      if (p.exitValue() != 0) {
        throw new IllegalStateException(what + " failed: " + out);
      }
      return out;
    } catch (IOException e) {
      throw new IllegalStateException(what + ": cannot read its output", e);
    } catch (InterruptedException e) {
      p.destroyForcibly();
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    } finally {
      try {
        Files.deleteIfExists(log);
      } catch (IOException e) {
        // a leftover temp file is harmless
      }
    }
  }

  @Override
  public void close() {
    connections.forEach(c -> {
      try {
        c.close();
      } catch (RuntimeException ignored) {
        // best effort
      }
    });
    environment.close();
  }
}
