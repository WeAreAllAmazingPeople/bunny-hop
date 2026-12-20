package be.amazingpeople.spring;

import com.rabbitmq.client.amqp.Connection;
import com.rabbitmq.client.amqp.Environment;
import com.rabbitmq.client.amqp.impl.AmqpEnvironmentBuilder;

/**
 * The dedicated pulse connection and the environment behind it, owned together so neither leaks
 * into the application context as a bean that could clash with the application's own (ADR-0004).
 */
public final class PulseAmqpConnection implements AutoCloseable {
  private final Environment environment;
  private final Connection connection;

  PulseAmqpConnection(String uri, String service) {
    this.environment =
        new AmqpEnvironmentBuilder().connectionSettings().uri(uri).environmentBuilder().build();
    this.connection = environment.connectionBuilder().name("pulse-" + service).build();
  }

  Connection connection() {
    return connection;
  }

  @Override
  public void close() {
    try {
      connection.close();
    } finally {
      environment.close();
    }
  }
}
