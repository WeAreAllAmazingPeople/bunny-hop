package be.amazingpeople.spring;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import be.amazingpeople.core.api.PulseListener;
import be.amazingpeople.core.api.RouteHealth;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.api.Status;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** SPEC FR-8: Micrometer meters and one log line per verdict transition. */
final class MetricsAndLogging {
  private MetricsAndLogging() {}

  static PulseListener composite(List<PulseListener> listeners) {
    return new PulseListener() {
      @Override
      public void verdictChanged(RouteHealth before, RouteHealth after) {
        listeners.forEach(l -> l.verdictChanged(before, after));
      }

      @Override
      public void verdict(RouteHealth health) {
        listeners.forEach(l -> l.verdict(health));
      }

      @Override
      public void probeSent(RouteId route) {
        listeners.forEach(l -> l.probeSent(route));
      }

      @Override
      public void relayed(RouteId route, int hop) {
        listeners.forEach(l -> l.relayed(route, hop));
      }

      @Override
      public void rejected(String reason) {
        listeners.forEach(l -> l.rejected(reason));
      }
    };
  }

  /** Logs transitions; WARN when a route gets worse. */
  static final class Logging implements PulseListener {
    private static final Logger LOG = LoggerFactory.getLogger("be.amazingpeople");

    @Override
    public void verdictChanged(RouteHealth before, RouteHealth after) {
      if (after.status() == Status.UP) {
        LOG.info("pulse route {} {} -> UP: {}", after.route(), before.status(), after.detail());
      } else {
        LOG.warn("pulse route {} {} -> {}: {}", after.route(), before.status(), after.status(),
            after.detail());
      }
    }
  }

  /** pulse.route.latency, pulse.route.status (0 UP, 1 UNKNOWN, 2 DEGRADED, 3 DOWN), counters. */
  static final class Metrics implements PulseListener {
    private final MeterRegistry registry;
    private final Map<String, AtomicInteger> status = new ConcurrentHashMap<>();

    Metrics(MeterRegistry registry) {
      this.registry = registry;
    }

    @Override
    public void verdict(RouteHealth health) {
      String route = health.route().value();
      status.computeIfAbsent(route, r -> {
        AtomicInteger value = new AtomicInteger();
        Gauge.builder("pulse.route.status", value, AtomicInteger::get).tag("route", r)
            .description("0 UP, 1 UNKNOWN, 2 DEGRADED, 3 DOWN").register(registry);
        return value;
      }).set(code(health.status()));
      Duration latency = health.latency();
      if (latency != null) {
        Timer.builder("pulse.route.latency").tag("route", route).register(registry).record(latency);
      }
    }

    @Override
    public void probeSent(RouteId route) {
      Counter.builder("pulse.probes.sent").tag("route", route.value()).register(registry)
          .increment();
    }

    @Override
    public void relayed(RouteId route, int hop) {
      Counter.builder("pulse.probes.relayed").tag("route", route.value()).register(registry)
          .increment();
    }

    @Override
    public void rejected(String reason) {
      Counter.builder("pulse.probes.rejected").tag("reason", reason).register(registry).increment();
    }

    static int code(Status s) {
      return switch (s) {
        case UP -> 0;
        case UNKNOWN -> 1;
        case DEGRADED -> 2;
        case DOWN -> 3;
      };
    }
  }
}
