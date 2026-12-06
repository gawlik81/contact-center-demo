# Redis envelope goldens

Wire format of the Redis pub/sub envelopes shared between backend instances:
- `fanout-*.json`: `cc:ws:fanout:<env>` (BE-175), HMAC-signed (BE-242);
- `session-control-*.json`: `cc:ws:session-control:<env>` (BE-233, BE-249);
- `plugin-sync-envelope.json`: `cc:plugin:sync:<env>` (BE-245), same signer.
- `*-canonical.json`: the NUL-separated text that is actually covered by the HMAC (`canonicalForSigning()`).

The signatures in the files are known-answer values computed with the FAKE secret in `RedisEnvelopeGoldenJsonTest`
(also reproduced independently with Python `hmac`).

What the HMAC covers: `canonicalForSigning()` (the envelope FIELDS in a fixed order, NUL-separated, plus the channel
name), not the JSON text of the envelope. So for a rolling deploy what must not change is:
1. the canonical text (field order, how UUIDs, enums, numbers are rendered, NUL separators);
2. the fields that `fromJson` recovers from the wire (an old instance's bytes must parse to the same values, so the same
   signature verifies; unknown fields from a newer sender must stay ignored);
3. for the fan-out envelope, the `payload` string itself: it is a signed field and is delivered verbatim, so the
   serialization of the WS event inside it (see `websocket/README.md`) is part of the cross-instance contract.
The byte layout of the envelope JSON (key order, explicit nulls, escaping) is NOT signed; it is pinned byte for byte as
an early warning because an old instance must still parse it, and any change should be a conscious decision.

`cache-*.json` are Redis VALUES (`GenericJackson2JsonRedisSerializer`, `@class` type ids): see the header of
`RedisCacheGoldenJsonTest`. Cache entries outlive a deploy, so the "frozen entry still deserialises" tests are the most
important ones after the upgrade.

A change here is a contract change between instances, not only with the frontend.
