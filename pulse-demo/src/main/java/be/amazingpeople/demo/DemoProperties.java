package be.amazingpeople.demo;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** {@code demo.ns} namespaces every business resource so test runs never collide. */
@ConfigurationProperties("demo")
public record DemoProperties(
    @DefaultValue("demo") String ns,
    @DefaultValue("amqp://guest:guest@localhost:5672/%2f") String brokerUri) {

  String name(String resource) {
    return ns + "." + resource;
  }
}
