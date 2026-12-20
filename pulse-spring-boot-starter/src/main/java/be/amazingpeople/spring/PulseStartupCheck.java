package be.amazingpeople.spring;

import be.amazingpeople.core.api.Depth;
import be.amazingpeople.core.api.HealthReport;
import be.amazingpeople.core.api.Pulse;
import be.amazingpeople.core.api.RouteHealth;
import be.amazingpeople.core.api.Status;
import be.amazingpeople.spring.PulseProperties.StartupMode;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.ApplicationListener;

/**
 * SPEC FR-2: probes every endpoint this service touches once it is up. Only LOCAL depth: other
 * services being down must never stop this one from starting.
 */
public class PulseStartupCheck
    implements ApplicationRunner, ApplicationListener<ApplicationReadyEvent>, DisposableBean {
  private static final Logger LOG = LoggerFactory.getLogger(PulseStartupCheck.class);

  private final Pulse pulse;
  private final PulseProperties.Startup settings;
  private final ApplicationEventPublisher events;
  private final ScheduledExecutorService retries =
      Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "pulse-startup");
        t.setDaemon(true);
        return t;
      });

  public PulseStartupCheck(
      Pulse pulse, PulseProperties.Startup settings, ApplicationEventPublisher events) {
    this.pulse = pulse;
    this.settings = settings;
    this.events = events;
  }

  /** FAIL_FAST and LOG_ONLY run before the application reports itself ready. */
  @Override
  public void run(ApplicationArguments args) {
    if (settings.mode() == StartupMode.READINESS) {
      return;
    }
    HealthReport report = pulse.check(Depth.LOCAL);
    if (report.status() == Status.UP) {
      LOG.info("pulse startup check passed for {} endpoint(s)", report.routes().size());
      return;
    }
    String failures = describe(report);
    if (settings.mode() == StartupMode.FAIL_FAST) {
      throw new IllegalStateException("pulse startup check failed: " + failures);
    }
    LOG.warn("pulse startup check failed (log-only): {}", failures);
  }

  @Override
  public void onApplicationEvent(ApplicationReadyEvent event) {
    afterReady();
  }

  /** READINESS: refuse traffic until the LOCAL check passes, retrying in the background. */
  public void afterReady() {
    if (settings.mode() != StartupMode.READINESS) {
      return;
    }
    HealthReport report = pulse.check(Depth.LOCAL);
    if (report.status() == Status.UP) {
      return;
    }
    LOG.warn("pulse: refusing traffic until healthy: {}", describe(report));
    AvailabilityChangeEvent.publish(events, this, ReadinessState.REFUSING_TRAFFIC);
    retries.schedule(this::retry, settings.retryInterval().toMillis(), TimeUnit.MILLISECONDS);
  }

  private void retry() {
    HealthReport report = pulse.check(Depth.LOCAL);
    if (report.status() == Status.UP) {
      LOG.info("pulse: startup check passed, accepting traffic");
      AvailabilityChangeEvent.publish(events, this, ReadinessState.ACCEPTING_TRAFFIC);
    } else {
      retries.schedule(this::retry, settings.retryInterval().toMillis(), TimeUnit.MILLISECONDS);
    }
  }

  private static String describe(HealthReport report) {
    return report.routes().stream()
        .filter(r -> r.status() != Status.UP)
        .map(RouteHealth::detail)
        .collect(Collectors.joining("; "));
  }

  @Override
  public void destroy() {
    retries.shutdownNow();
  }
}
