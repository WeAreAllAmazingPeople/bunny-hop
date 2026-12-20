package be.amazingpeople.visualizer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * The renderer's small helpers state their contract instead of failing with whatever the JDK
 * throws (CodeQL: "Missing catch of NumberFormatException", "Array index out of bounds"; F-39).
 */
class LottieRendererContractTest {
  @Test
  void rgbTurnsAHexColourIntoUnitFractions() {
    assertThat(LottieRenderer.rgb("#FF8000")).containsExactly(1.0, 128 / 255.0, 0.0);
  }

  @Test
  void rgbRejectsAnythingButHashAndSixHexDigits() {
    for (String bad : new String[] {"FF8000", "#FF80", "#FF80001", "#GG8000", "#-F8000", ""}) {
      assertThatThrownBy(() -> LottieRenderer.rgb(bad))
          .as(bad)
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("#RRGGBB");
    }
  }

  @Test
  void mapPairsKeysWithValuesInOrder() {
    assertThat(LottieRenderer.map("a", 1, "b", 2)).containsExactly(
        java.util.Map.entry("a", 1), java.util.Map.entry("b", 2));
  }

  @Test
  void mapRejectsAKeyWithoutAValue() {
    assertThatThrownBy(() -> LottieRenderer.map("a", 1, "b"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("key/value pairs");
  }

  @Test
  void mapRejectsAKeyThatIsNotAString() {
    assertThatThrownBy(() -> LottieRenderer.map(1, "a"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("key");
  }
}
