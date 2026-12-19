# ADR-0002: RabbitMQ AMQP 1.0 Java client as the transport
* Status: accepted · Date: 2026-12-19

## Context
RabbitMQ 4 makes AMQP 1.0 a core protocol. The AMQP 1.0 Java client (`com.rabbitmq.client:amqp-client`)
covers queues **and** streams (offsets, Bloom and SQL filters), management over AMQP (declare, bind,
inspect) and connection/topology recovery — one dependency for everything pulse needs.
Spring AMQP 4 adds an AMQP 1.0 module, but pulse must not dictate the application's messaging stack.

## Decision
`pulse-rabbitmq` implements the core SPI with the AMQP 1.0 client directly. It uses the application's
broker but its **own connection** (ADR-0004) and one anonymous publisher with per-message addresses.

## Consequences
+ Streams with server-side filters (ADR-0008) are first class.
+ Confirmed publishes give fast, precise failures (F-11).
− An AMQP 0-9-1 transport would be a second adapter (the SPI allows it; out of scope).
