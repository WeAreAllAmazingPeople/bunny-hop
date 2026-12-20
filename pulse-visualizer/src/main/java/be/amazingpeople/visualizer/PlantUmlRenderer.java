package be.amazingpeople.visualizer;

import be.amazingpeople.core.api.Lane;
import be.amazingpeople.visualizer.Graph.Edge;
import be.amazingpeople.visualizer.Graph.Node;

/** PlantUML component diagram: queues as {@code queue}, streams as {@code collections}. */
final class PlantUmlRenderer {
  private PlantUmlRenderer() {}

  static String render(Graph g) {
    StringBuilder out = new StringBuilder("@startuml\n");
    out.append("' bunny-hop topology (generated)\n");
    out.append("left to right direction\nskinparam shadowing false\n");
    out.append("skinparam defaultFontName Arial\nskinparam ArrowThickness 2\n");
    if (g.nodes().isEmpty()) {
      return out.append("note \"no routes configured\" as empty\n@enduml\n").toString();
    }
    for (Node n : g.nodes()) {
      String label = n.label().replace("\"", "'");
      out.append(switch (n.kind()) {
        case SERVICE -> "rectangle \"" + label + "\" as " + n.id() + " #FFFFFF";
        case QUEUE -> "queue \"" + label + "\" as " + n.id() + " #F7E3D6";
        case STREAM -> "collections \"" + label + "\\n(stream)\" as " + n.id() + " #D7EEE8";
      }).append('\n');
    }
    for (Edge e : g.edges()) {
      out.append(e.from().id()).append(" -[").append(e.health().hex)
          .append(e.lane() == Lane.SHADOW ? ",dashed" : "").append("]-> ").append(e.to().id());
      if (e.publish()) {
        out.append(" : ").append(e.route()).append(" #").append(e.hop()).append("\\n")
            .append(Graph.label(e).substring(Graph.label(e).indexOf("· ") + 2));
      }
      out.append('\n');
    }
    out.append("legend right\n");
    out.append("  solid = in-band, dashed = shadow\n");
    out.append("  green = UP, amber = DEGRADED, red = DOWN, grey = not checked or not reached\n");
    out.append("endlegend\n@enduml\n");
    return out.toString();
  }
}
