package be.amazingpeople.visualizer;

import be.amazingpeople.core.api.Lane;
import be.amazingpeople.visualizer.Graph.Edge;
import be.amazingpeople.visualizer.Graph.Node;

/** Mermaid flowchart. Shadow hops are dashed, in-band hops solid; colours come from verdicts. */
final class MermaidRenderer {
  private MermaidRenderer() {}

  static String render(Graph g) {
    StringBuilder out = new StringBuilder("flowchart LR\n");
    out.append("  %% bunny-hop topology (generated) - dashed: shadow lane, solid: in-band\n");
    if (g.nodes().isEmpty()) {
      return out.append("  empty[\"no routes configured\"]\n").toString();
    }
    for (Node n : g.nodes()) {
      String label = escape(n.label());
      out.append("  ").append(n.id()).append(switch (n.kind()) {
        case SERVICE -> "([\"" + label + "\"]):::service";
        case QUEUE -> "[(\"" + label + "<br/>queue\")]:::queue";
        case STREAM -> "{{\"" + label + "<br/>stream\"}}:::stream";
      }).append('\n');
    }
    for (Edge e : g.edges()) {
      String arrow = e.lane() == Lane.SHADOW ? " -.->" : " -->";
      out.append("  ").append(e.from().id()).append(arrow);
      if (e.publish()) {
        out.append("|\"").append(escape(Graph.label(e))).append("\"|");
      }
      out.append(' ').append(e.to().id()).append('\n');
    }
    out.append("  classDef service fill:#FFFFFF,stroke:#1B1F27,stroke-width:2px,color:#1B1F27\n");
    out.append("  classDef queue fill:#F7E3D6,stroke:#A63F14,color:#1B1F27\n");
    out.append("  classDef stream fill:#D7EEE8,stroke:#14584B,color:#1B1F27\n");
    for (int i = 0; i < g.edges().size(); i++) {
      out.append("  linkStyle ").append(i).append(" stroke:").append(g.edges().get(i).health().hex)
          .append(",stroke-width:3px\n");
    }
    return out.toString();
  }

  private static String escape(String s) {
    return s.replace("\"", "#quot;");
  }
}
