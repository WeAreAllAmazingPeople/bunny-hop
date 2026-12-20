package be.amazingpeople.demo;

import com.rabbitmq.client.amqp.Management;
import be.amazingpeople.core.api.Pulse;
import be.amazingpeople.core.api.RouteHealth;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.api.Status;
import be.amazingpeople.rabbitmq.RabbitBroker;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

/** Boots the demo services as real Spring Boot applications against a real broker. */
final class DemoCluster implements AutoCloseable {
  static final RouteId ORDER_FLOW = new RouteId("order-flow");
  static final RouteId INVOICE_FLOW = new RouteId("invoice-flow");

  final String ns = "demo-" + UUID.randomUUID().toString().substring(0, 6);
  final RabbitBroker broker = RabbitBroker.connectOrSkip();
  final Map<String, ConfigurableApplicationContext> services = new LinkedHashMap<>();
  private final HttpClient http = HttpClient.newHttpClient();
  private final List<String> extraArgs = new ArrayList<>();

  DemoCluster withArgs(String... args) {
    extraArgs.addAll(List.of(args));
    return this;
  }

  ConfigurableApplicationContext start(String service, String... profiles) {
    List<String> args = new ArrayList<>(List.of(
        "--server.port=0",
        "--demo.ns=" + ns,
        "--demo.broker-uri=" + RabbitBroker.uri(),
        "--pulse.broker.uri=" + RabbitBroker.uri(),
        "--pulse.schedule.interval=1s",
        "--pulse.schedule.initial-delay=0s",
        "--spring.application.name=" + service));
    args.addAll(extraArgs);
    List<String> all = new ArrayList<>(List.of(service));
    all.addAll(List.of(profiles));
    ConfigurableApplicationContext ctx = new SpringApplicationBuilder(DemoApplication.class)
        .profiles(all.toArray(String[]::new)).run(args.toArray(String[]::new));
    services.put(service, ctx);
    return ctx;
  }

  void stop(String service) {
    ConfigurableApplicationContext ctx = services.remove(service);
    if (ctx != null) {
      ctx.close();
    }
  }

  ConfigurableApplicationContext ctx(String service) {
    return java.util.Objects.requireNonNull(services.get(service), service + " is not running");
  }

  <T> T bean(String service, Class<T> type) {
    return ctx(service).getBean(type);
  }

  Pulse pulse(String service) {
    return bean(service, Pulse.class);
  }

  RouteHealth check(String service, RouteId route) {
    return pulse(service).check(route);
  }

  String endpoint(String name) {
    return ns + "." + name;
  }

  Management management() {
    return broker.management();
  }

  HttpResponse<String> http(String service, String method, String path) {
    var server = java.util.Objects.requireNonNull(
        ((WebServerApplicationContext) ctx(service)).getWebServer(), "web server");
    int port = server.getPort();
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
        .timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json");
    b = method.equals("POST") ? b.POST(HttpRequest.BodyPublishers.ofString("{}")) : b.GET();
    try {
      return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    } catch (IOException e) {
      throw new IllegalStateException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  /** Waits for the scheduler (1 s interval) to bring a route to the given status. */
  RouteHealth awaitStatus(String service, RouteId route, Status expected, Duration max) {
    long deadline = System.nanoTime() + max.toNanos();
    RouteHealth h = pulse(service).current().route(route).orElseThrow();
    while (h.status() != expected && System.nanoTime() < deadline) {
      sleep(200);
      h = pulse(service).current().route(route).orElseThrow();
    }
    return h;
  }

  static void await(BooleanSupplier condition, Duration max) {
    long deadline = System.nanoTime() + max.toNanos();
    while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
      sleep(100);
    }
  }

  static void sleep(long ms) {
    try {
      Thread.sleep(ms);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  @Override
  public void close() {
    new ArrayList<>(services.keySet()).forEach(this::stop);
    Management m = management();
    for (String q : List.of("payments.q", "shipping.s", "invoices.q")) {
      for (String prefix : List.of("", "pulse.shadow.", "pulse.local.orders.",
          "pulse.local.payments.", "pulse.local.shipping.")) {
        try {
          m.queueDelete(prefix + endpoint(q));
        } catch (RuntimeException ignored) {
          // best effort
        }
      }
    }
    try {
      m.exchangeDelete(endpoint("orders.x"));
    } catch (RuntimeException ignored) {
      // best effort
    }
    broker.close();
  }
}
