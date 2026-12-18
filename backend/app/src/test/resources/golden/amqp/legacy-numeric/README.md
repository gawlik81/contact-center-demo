# AMQP legacy numeric Instants (BE-280 dual-read)

Messages as instances BEFORE BE-280 sent them: `Instant` as a JSON number of epoch seconds. New producers write ISO-8601
(see `../`), but during a rolling deploy (and for messages already queued / in the DLQ) consumers still receive numbers.

**These files are NORMALIZED, not raw broker bytes.** They were captured through the test helper's `readTree` round trip,
which turned the real wire value (plain decimal, e.g. `1793787330.123456789`) into a double rendered in exponent notation
(`1.793787330123456E9`). They are useful for the envelope shape and the listener parameter types. The exact numeric wire form
(nanoseconds included) is covered by the raw-bytes test `dualReadRawNumericBytes` in `AmqpMessageGoldenJsonTest`, which feeds
literal bytes to the converter without any round trip.

INPUT FIXTURES, frozen on purpose: never regenerate with `-Dgolden.update=true`. Remove them together with the dual-read
tests once no instance older than BE-280 can publish and the queues were drained.
