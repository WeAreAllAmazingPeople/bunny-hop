package be.amazingpeople.visualizer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonTest {
  @Test
  void writesNestedStructuresInOrder() {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("a", 1);
    m.put("b", List.of(true, 2.5, 3.0, 0.12345));
    m.put("c", Map.of());
    assertThat(Json.write(m)).isEqualTo("{\"a\":1,\"b\":[true,2.5,3,0.1235],\"c\":{}}");
    assertThat(Json.write(List.of())).isEqualTo("[]");
  }

  @Test
  void escapesStrings() {
    assertThat(Json.write("q\"b\\n\nt\u0001")).isEqualTo("\"q\\\"b\\\\n\\nt\\u0001\"");
    assertThat(Json.write(" ~")).isEqualTo("\" ~\"");
  }

  @Test
  void refusesNonJsonValues() {
    assertThatThrownBy(() -> Json.write(new Object())).isInstanceOf(IllegalArgumentException.class);
  }
}
