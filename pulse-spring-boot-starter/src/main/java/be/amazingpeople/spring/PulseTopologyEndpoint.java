package be.amazingpeople.spring;

import be.amazingpeople.core.api.Pulse;
import be.amazingpeople.core.api.Topology;
import be.amazingpeople.visualizer.DiagramFormat;
import be.amazingpeople.visualizer.Diagrams;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.annotation.Selector;
import org.springframework.boot.actuate.endpoint.web.WebEndpointResponse;
import org.springframework.boot.actuate.endpoint.web.annotation.WebEndpoint;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;

/**
 * {@code GET /actuator/pulsetopology/{mermaid|plantuml|lottie}[?live=false]}: the whole topology,
 * coloured by this service's latest verdicts unless {@code live=false}. Never blocks on the broker.
 */
@WebEndpoint(id = "pulsetopology")
public class PulseTopologyEndpoint {
  private static final MimeType TEXT = MimeType.valueOf("text/plain;charset=UTF-8");

  private final Topology topology;
  private final Pulse pulse;

  public PulseTopologyEndpoint(Topology topology, Pulse pulse) {
    this.topology = topology;
    this.pulse = pulse;
  }

  @ReadOperation(produces = {"text/plain", "application/json"})
  public WebEndpointResponse<String> diagram(@Selector String format, @Nullable Boolean live) {
    DiagramFormat f;
    try {
      f = DiagramFormat.parse(format);
    } catch (IllegalArgumentException e) {
      return new WebEndpointResponse<>(String.valueOf(e.getMessage()),
          WebEndpointResponse.STATUS_BAD_REQUEST, TEXT);
    }
    String body = Boolean.FALSE.equals(live)
        ? Diagrams.render(topology, f)
        : Diagrams.render(topology, pulse.current(), f);
    MimeType type = f == DiagramFormat.LOTTIE ? MimeTypeUtils.APPLICATION_JSON : TEXT;
    return new WebEndpointResponse<>(body, WebEndpointResponse.STATUS_OK, type);
  }
}
