# RabbitMQ message goldens

Messages as `Jackson2JsonMessageConverter` (`RabbitMQConfig#jacksonMessageConverter`) puts them on the broker:
`contentType`, `contentEncoding`, the `__TypeId__` header (sender's class name) and the JSON body, for
`agent.status.changed`, `contact.assigned`, `call.incoming` (CallEvent with the nested `@class` of `CustomerCliResult`)
and an `email.*` event. `RabbitToWebSocketRelay` reads most of them as `Map<String,String>` (inferred listener type), so
numbers/ISO strings are coerced to strings there: the "frozen" tests feed these files to the converter like a listener
receives them.

During a rolling deploy old and new instances exchange these messages: a change here (body shape, `__TypeId__`,
trusted-packages behaviour, number vs ISO instants) is a contract change between instances.

**BE-280:** every `Instant` is an ISO-8601 string (`WRITE_DATES_AS_TIMESTAMPS` disabled on the AMQP mapper). Before BE-280
they were plain decimal epoch seconds (`1793787330.123456789`, no precision lost) except
`AgentStatusChangedEvent.statusSince`; the gain is consistency with STOMP/REST/Redis. The pre-BE-280 messages are in
`legacy-numeric/` (normalized files, see its README) and in the raw-bytes dual-read test, which feed the dual-read
tests (consumers read both shapes during a rolling deploy and for messages already queued).
