package be.amazingpeople.spring;

import be.amazingpeople.core.api.HealthReport;
import be.amazingpeople.core.api.RouteHealth;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** JSON-friendly views of verdicts (no framework-specific serialisation needed). */
final class Reports {
  private Reports() {}

  static Map<String, Object> report(HealthReport report) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("status", report.status().name());
    m.put("at", report.at().toString());
    List<Map<String, Object>> routes = report.routes().stream().map(Reports::route).toList();
    m.put("routes", routes);
    return m;
  }

  static Map<String, Object> route(RouteHealth h) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("route", h.route().value());
    m.put("status", h.status().name());
    m.put("consecutiveFailures", h.consecutiveFailures());
    Duration latency = h.latency();
    if (latency != null) {
      m.put("latencyMs", latency.toMillis());
    }
    m.put("detail", h.detail());
    if (h.failedAtHop() != RouteHealth.NO_FAILED_HOP) {
      m.put("failedAtHop", h.failedAtHop());
    }
    Instant at = h.checkedAt();
    if (at != null) {
      m.put("checkedAt", at.toString());
    }
    return m;
  }
}
