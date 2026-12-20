package be.amazingpeople.spring;

import be.amazingpeople.core.api.Depth;
import be.amazingpeople.core.api.Pulse;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * SPEC FR-3: one LOCAL and one ROUTES check per interval, with jitter so a fleet of instances never
 * probes in lock-step (no thundering herd on the broker).
 */
public class PulseScheduler implements SmartLifecycle {
  private static final Logger LOG = LoggerFactory.getLogger(PulseScheduler.class);

  private final Pulse pulse;
  private final PulseProperties.Schedule settings;
  private final AtomicReference<ScheduledExecutorService> executor = new AtomicReference<>();

  public PulseScheduler(Pulse pulse, PulseProperties.Schedule settings) {
    this.pulse = pulse;
    this.settings = settings;
  }

  static long nextDelayMillis(Duration interval, double jitter) {
    double factor = 1 + jitter * (2 * ThreadLocalRandom.current().nextDouble() - 1);
    return Math.round(interval.toMillis() * factor);
  }

  @Override
  public void start() {
    ScheduledExecutorService e = Executors.newSingleThreadScheduledExecutor(r -> {
      Thread t = new Thread(r, "pulse-scheduler");
      t.setDaemon(true);
      return t;
    });
    ScheduledExecutorService previous = executor.getAndSet(e);
    if (previous != null) {
      previous.shutdownNow();
    }
    e.schedule(this::tick, settings.initialDelay().toMillis(), TimeUnit.MILLISECONDS);
  }

  private void tick() {
    try {
      pulse.check(Depth.LOCAL);
      pulse.check(Depth.ROUTES);
    } catch (RuntimeException e) {
      LOG.warn("pulse check failed unexpectedly", e);
    }
    ScheduledExecutorService e = executor.get();
    if (e != null && !e.isShutdown()) {
      e.schedule(this::tick, nextDelayMillis(settings.interval(), settings.jitter()),
          TimeUnit.MILLISECONDS);
    }
  }

  @Override
  public void stop() {
    ScheduledExecutorService e = executor.getAndSet(null);
    if (e != null) {
      e.shutdownNow();
    }
  }

  @Override
  public boolean isRunning() {
    return executor.get() != null;
  }
}
