package io.rabbitpulse.spring;

import com.rabbitmq.client.amqp.Connection;
import com.rabbitmq.client.amqp.impl.AmqpEnvironmentBuilder;
import io.micrometer.core.instrument.MeterRegistry;
import io.rabbitpulse.core.PulseBuilder;
import io.rabbitpulse.core.api.Pulse;
import io.rabbitpulse.core.api.PulseListener;
import io.rabbitpulse.core.api.Topology;
import io.rabbitpulse.core.spi.ProbeTransport;
import io.rabbitpulse.rabbitmq.AmqpProbeTransport;
import io.rabbitpulse.rabbitmq.AmqpTransportOptions;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** Wires rabbit-pulse into a Spring Boot application. Disable with {@code pulse.enabled=false}. */
@AutoConfiguration
@ConditionalOnProperty(prefix = "pulse", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(PulseProperties.class)
public class PulseAutoConfiguration {

  static String serviceName(PulseProperties properties, Environment environment) {
    String service = properties.service();
    if (service == null) {
      service = environment.getProperty("spring.application.name");
    }
    if (service == null) {
      throw new IllegalStateException("set pulse.service or spring.application.name");
    }
    return service;
  }

  @Bean
  @ConditionalOnMissingBean
  public Topology pulseTopology(PulseProperties properties) {
    return properties.topology();
  }

  @Bean(destroyMethod = "close")
  @ConditionalOnMissingBean
  public Pulse pulse(
      PulseProperties properties,
      Environment environment,
      Topology topology,
      ProbeTransport transport,
      ObjectProvider<MeterRegistry> registry) {
    String key = properties.signingKey();
    if (key == null) {
      throw new IllegalStateException(
          "pulse.signing-key is required (a shared secret of at least 32 characters)");
    }
    List<PulseListener> listeners = new ArrayList<>();
    listeners.add(new MetricsAndLogging.Logging());
    registry.ifAvailable(r -> listeners.add(new MetricsAndLogging.Metrics(r)));
    return PulseBuilder.forService(serviceName(properties, environment))
        .topology(topology)
        .transport(transport)
        .signingKey(key)
        .failureThreshold(properties.failureThreshold())
        .localTimeout(properties.localTimeout())
        .listener(MetricsAndLogging.composite(listeners))
        .build();
  }

  @Bean
  public PulseStartupCheck pulseStartupCheck(
      Pulse pulse, PulseProperties properties, ApplicationEventPublisher events) {
    return new PulseStartupCheck(pulse, properties.startup(), events);
  }

  @Bean
  @ConditionalOnProperty(prefix = "pulse.schedule", name = "enabled", havingValue = "true",
      matchIfMissing = true)
  public PulseScheduler pulseScheduler(Pulse pulse, PulseProperties properties) {
    return new PulseScheduler(pulse, properties.schedule());
  }

  /** The default transport: a dedicated AMQP 1.0 connection (ADR-0004). */
  @Configuration(proxyBeanMethods = false)
  @ConditionalOnMissingBean(ProbeTransport.class)
  static class AmqpTransportConfiguration {
    @Bean(destroyMethod = "close")
    com.rabbitmq.client.amqp.Environment pulseAmqpEnvironment(PulseProperties properties) {
      return new AmqpEnvironmentBuilder().connectionSettings().uri(properties.broker().uri())
          .environmentBuilder().build();
    }

    @Bean(destroyMethod = "close")
    Connection pulseAmqpConnection(
        com.rabbitmq.client.amqp.Environment amqp, PulseProperties properties, Environment env) {
      return amqp.connectionBuilder().name("pulse-" + serviceName(properties, env)).build();
    }

    @Bean(destroyMethod = "") // closed by the Pulse that owns it
    ProbeTransport pulseTransport(Connection connection, PulseProperties properties, Environment env) {
      return new AmqpProbeTransport(connection, serviceName(properties, env),
          AmqpTransportOptions.defaults());
    }
  }

  /** Health indicator named "pulse" when Spring Boot health is on the classpath. */
  @Configuration(proxyBeanMethods = false)
  @ConditionalOnClass(name = "org.springframework.boot.health.contributor.HealthIndicator")
  static class HealthConfiguration {
    @Bean(name = "pulseHealthIndicator") // health contributor name: "pulse"
    @ConditionalOnMissingBean
    PulseHealthIndicator pulseHealthIndicator(Pulse pulse) {
      return new PulseHealthIndicator(pulse);
    }
  }

  /** Actuator endpoint when actuator is on the classpath. */
  @Configuration(proxyBeanMethods = false)
  @ConditionalOnClass(name = "org.springframework.boot.actuate.endpoint.annotation.Endpoint")
  static class EndpointConfiguration {
    @Bean
    @ConditionalOnMissingBean
    PulseEndpoint pulseEndpoint(Pulse pulse) {
      return new PulseEndpoint(pulse);
    }
  }
}
