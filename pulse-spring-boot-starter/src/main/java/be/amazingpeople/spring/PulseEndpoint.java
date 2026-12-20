package be.amazingpeople.spring;

import be.amazingpeople.core.api.Depth;
import be.amazingpeople.core.api.Pulse;
import be.amazingpeople.core.api.RouteId;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.annotation.Selector;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;

/**
 * {@code GET /actuator/pulse} (cached), {@code POST /actuator/pulse} (run now; body {@code
 * {"depth":"local"|"routes"}}), {@code POST /actuator/pulse/{route}} (one route now). SPEC FR-5.
 */
@Endpoint(id = "pulse")
public class PulseEndpoint {
  private final Pulse pulse;

  public PulseEndpoint(Pulse pulse) {
    this.pulse = pulse;
  }

  @ReadOperation
  public Map<String, Object> report() {
    return Reports.report(pulse.current());
  }

  @WriteOperation
  public Map<String, Object> check(@Nullable String depth) {
    Depth d = depth == null ? Depth.ROUTES : Depth.valueOf(depth.toUpperCase(Locale.ROOT));
    return Reports.report(pulse.check(d));
  }

  @WriteOperation
  public Map<String, Object> checkRoute(@Selector String route) {
    return Reports.route(pulse.check(new RouteId(route)));
  }
}
