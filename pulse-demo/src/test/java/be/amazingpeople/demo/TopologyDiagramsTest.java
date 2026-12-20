package be.amazingpeople.demo;

import static org.assertj.core.api.Assertions.assertThat;

import be.amazingpeople.core.api.HealthReport;
import be.amazingpeople.core.api.RouteHealth;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.api.Status;
import be.amazingpeople.core.api.Topology;
import be.amazingpeople.spring.PulseProperties;
import be.amazingpeople.visualizer.DiagramFormat;
import be.amazingpeople.visualizer.Diagrams;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/**
 * Golden files: docs/diagrams/topology*.{mmd,puml,json} are generated from the real
 * application.yml. If the topology changes, regenerate with {@code -Dpulse.golden.update=true}.
 */
class TopologyDiagramsTest {
  static final Path DOCS = Path.of("..", "docs", "diagrams");
  static final Instant T = Instant.parse("2026-12-19T05:00:00Z");

  static Topology demoTopology() throws IOException {
    StandardEnvironment env = new StandardEnvironment();
    new YamlPropertySourceLoader().load("demo", new ClassPathResource("application.yml"))
        .forEach(ps -> env.getPropertySources().addLast(ps));
    return Binder.get(env).bind("pulse", PulseProperties.class).get().topology();
  }

  /** A sample of live colouring: order-flow broken at hop 1, invoice-flow healthy. */
  static HealthReport sampleHealth() {
    return HealthReport.of(List.of(
        new RouteHealth(new RouteId("order-flow"), Status.DOWN, 2, null, "sample", T, 1),
        new RouteHealth(new RouteId("invoice-flow"), Status.UP, 0, Duration.ofMillis(9), "ok", T, -1)), T);
  }

  @Test
  void committedDiagramsMatchTheConfiguredTopology() throws IOException {
    Topology topology = demoTopology();
    assertThat(topology.routes()).extracting(r -> r.id().value())
        .containsExactly("order-flow", "invoice-flow");
    boolean update = Boolean.getBoolean("pulse.golden.update");
    for (DiagramFormat f : DiagramFormat.values()) {
      check(DOCS.resolve("topology." + f.extension()), Diagrams.render(topology, f), update);
      check(DOCS.resolve("topology-live." + f.extension()),
          Diagrams.render(topology, sampleHealth(), f), update);
    }
  }

  static void check(Path file, String rendered, boolean update) throws IOException {
    if (update) {
      Files.writeString(file, rendered, StandardCharsets.UTF_8);
    }
    assertThat(file).as("regenerate with -Dpulse.golden.update=true").exists();
    assertThat(Files.readString(file, StandardCharsets.UTF_8)).as(file.toString()).isEqualTo(rendered);
  }
}
