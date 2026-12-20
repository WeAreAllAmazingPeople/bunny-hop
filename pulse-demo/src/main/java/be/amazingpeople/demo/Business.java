package be.amazingpeople.demo;

import com.rabbitmq.client.amqp.Connection;
import com.rabbitmq.client.amqp.Consumer;
import com.rabbitmq.client.amqp.ConsumerBuilder;
import com.rabbitmq.client.amqp.Message;
import com.rabbitmq.client.amqp.Publisher;
import be.amazingpeople.core.api.Pulse;
import be.amazingpeople.rabbitmq.ProbeFilters;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

/** The demo's business code, one nested class per responsibility. */
public final class Business {
  private Business() {}

  static String text(Message m) {
    return new String(m.body(), StandardCharsets.UTF_8);
  }

  /** orders: publishes order events to the orders.x topic exchange. */
  @Service
  @Profile("orders")
  public static class Orders implements DisposableBean {
    private final Publisher publisher;

    Orders(Connection businessConnection, DemoProperties demo) {
      this.publisher = businessConnection.publisherBuilder().exchange(demo.name("orders.x"))
          .key("order.created").build();
    }

    public void place(String orderId) {
      publisher.publish(publisher.message(orderId.getBytes(StandardCharsets.UTF_8)), ctx -> {});
    }

    @Override
    public void destroy() {
      publisher.close();
    }
  }

  /** payments: charges orders, then feeds the shipping stream and the invoices queue. */
  @Service
  @Profile("payments")
  public static class Payments implements DisposableBean {
    private final Publisher shipping;
    private final Publisher invoices;

    Payments(Connection businessConnection, DemoProperties demo) {
      this.shipping = businessConnection.publisherBuilder().queue(demo.name("shipping.s")).build();
      this.invoices = businessConnection.publisherBuilder().queue(demo.name("invoices.q")).build();
    }

    /**
     * Returns once the broker has confirmed both messages. Without confirms, a message on this
     * connection and a probe on pulse's connection have no defined order in the queue (F-30).
     */
    void charge(String orderId) {
      byte[] body = orderId.getBytes(StandardCharsets.UTF_8);
      java.util.concurrent.CountDownLatch confirmed = new java.util.concurrent.CountDownLatch(2);
      shipping.publish(shipping.message(body), ctx -> confirmed.countDown());
      invoices.publish(invoices.message(body), ctx -> confirmed.countDown());
      try {
        if (!confirmed.await(10, java.util.concurrent.TimeUnit.SECONDS)) {
          throw new IllegalStateException("broker did not confirm order " + orderId);
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException("interrupted while charging " + orderId, e);
      }
    }

    @Override
    public void destroy() {
      shipping.close();
      invoices.close();
    }
  }

  /** payments.q is probed on the SHADOW lane: its consumer needs no pulse code at all. */
  @Component
  @Profile("payments")
  static class PaymentListener implements DisposableBean {
    private final Consumer consumer;

    PaymentListener(Connection businessConnection, DemoProperties demo, Payments payments,
        GroundTruth truth) {
      this.consumer = businessConnection.consumerBuilder().queue(demo.name("payments.q"))
          .messageHandler((ctx, msg) -> {
            truth.observe(msg);
            payments.charge(text(msg));
            ctx.accept();
          }).build();
    }

    @Override
    public void destroy() {
      consumer.close();
    }
  }

  /** shipping: prints invoices (the chaos-monkey target). */
  @Service
  @Profile("shipping")
  public static class InvoicePrinter {
    private final List<String> printed = new CopyOnWriteArrayList<>();

    public void print(String orderId) {
      printed.add(orderId);
    }

    /**
     * Always access state through methods: AOP (e.g. Chaos Monkey) may hand out a CGLIB proxy
     * whose fields are never initialised (F-16).
     */
    public List<String> printed() {
      return List.copyOf(printed);
    }
  }

  /**
   * shipping: two in-band consumers. The stream consumer filters probes server-side; the queue
   * consumer puts the pulse guard in front of business code (SPEC FR-4.4).
   */
  @Component
  @Profile("shipping")
  public static class Shipping implements DisposableBean {
    private final List<String> shipped = new CopyOnWriteArrayList<>();
    private final InvoicePrinter printer;
    private final Consumer streamConsumer;
    private final Consumer invoiceConsumer;

    Shipping(Connection businessConnection, DemoProperties demo, Pulse pulse,
        InvoicePrinter printer, GroundTruth truth) {
      this.printer = printer;
      ConsumerBuilder stream = businessConnection.consumerBuilder().queue(demo.name("shipping.s"))
          .messageHandler((ctx, msg) -> {
            truth.observe(msg);
            shipped.add(text(msg));
            ctx.accept();
          });
      this.streamConsumer = ProbeFilters.excludeProbes(
          stream.stream().offset(ConsumerBuilder.StreamOffsetSpecification.NEXT)).builder().build();
      String invoices = demo.name("invoices.q");
      this.invoiceConsumer = businessConnection.consumerBuilder().queue(invoices)
          .messageHandler(ProbeFilters.guarded(pulse.guard(invoices), (ctx, msg) -> {
            truth.observe(msg);
            printer.print(text(msg));
            ctx.accept();
          })).build();
    }

    public List<String> shipped() {
      return List.copyOf(shipped);
    }

    public List<String> invoiced() {
      return printer.printed();
    }

    @Override
    public void destroy() {
      streamConsumer.close();
      invoiceConsumer.close();
    }
  }
}
