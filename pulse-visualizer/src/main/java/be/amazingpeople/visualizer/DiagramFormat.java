package be.amazingpeople.visualizer;

import java.util.Arrays;
import java.util.Locale;

/** Output formats. */
public enum DiagramFormat {
  /** Mermaid flowchart: renders on GitHub, GitLab, Confluence and most Markdown viewers. */
  MERMAID("text/plain", "mmd"),
  /** PlantUML component diagram. */
  PLANTUML("text/plain", "puml"),
  /** Lottie animation (LottieFiles, lottie-web): probes travelling every route. */
  LOTTIE("application/json", "json");

  private final String mediaType;
  private final String extension;

  DiagramFormat(String mediaType, String extension) {
    this.mediaType = mediaType;
    this.extension = extension;
  }

  public String mediaType() {
    return mediaType;
  }

  public String extension() {
    return extension;
  }

  /** Case-insensitive lookup, e.g. {@code "mermaid"}. */
  public static DiagramFormat parse(String name) {
    try {
      return valueOf(name.toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException(
          "unknown diagram format '" + name + "', use one of " + Arrays.toString(values()), e);
    }
  }
}
