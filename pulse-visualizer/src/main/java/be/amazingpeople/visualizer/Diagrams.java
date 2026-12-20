package be.amazingpeople.visualizer;

import be.amazingpeople.core.api.HealthReport;
import be.amazingpeople.core.api.Topology;
import org.jspecify.annotations.Nullable;

/**
 * Draws a topology. With a {@link HealthReport}, every hop is coloured by what the latest probe
 * proved: worked (green), slow or suspect (amber), broke (red), or never reached / not checked
 * (grey).
 */
public final class Diagrams {
  private Diagrams() {}

  public static String render(Topology topology, DiagramFormat format) {
    return render(topology, null, format);
  }

  public static String render(Topology topology, @Nullable HealthReport health, DiagramFormat format) {
    Graph graph = Graph.of(topology, health);
    return switch (format) {
      case MERMAID -> MermaidRenderer.render(graph);
      case PLANTUML -> PlantUmlRenderer.render(graph);
      case LOTTIE -> LottieRenderer.render(graph);
    };
  }
}
