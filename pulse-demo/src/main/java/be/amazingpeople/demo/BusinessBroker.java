package be.amazingpeople.demo;

import com.rabbitmq.client.amqp.Connection;
import com.rabbitmq.client.amqp.Environment;
import com.rabbitmq.client.amqp.Management;
import com.rabbitmq.client.amqp.impl.AmqpEnvironmentBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The business side: its own connection and the business topology (owned by the business, never
 * by pulse). Declared idempotently by every service.
 */
@Configuration(proxyBeanMethods = false)
class BusinessBroker {

  @Bean(destroyMethod = "close")
  Environment businessEnvironment(DemoProperties demo) {
    return new AmqpEnvironmentBuilder().connectionSettings().uri(demo.brokerUri())
        .environmentBuilder().build();
  }

  @Bean(destroyMethod = "close")
  Connection businessConnection(Environment businessEnvironment, DemoProperties demo) {
    Connection c = businessEnvironment.connectionBuilder().name("business").build();
    try (Management m = c.management()) {
      m.exchange(demo.name("orders.x")).type(Management.ExchangeType.TOPIC).declare();
      m.queue(demo.name("payments.q")).type(Management.QueueType.QUORUM).declare();
      m.binding().sourceExchange(demo.name("orders.x")).destinationQueue(demo.name("payments.q"))
          .key("order.#").bind(); // a wildcard business binding: shadow keys must not match it
      m.queue(demo.name("shipping.s")).type(Management.QueueType.STREAM).declare();
      m.queue(demo.name("invoices.q")).type(Management.QueueType.QUORUM).declare();
    }
    return c;
  }
}
