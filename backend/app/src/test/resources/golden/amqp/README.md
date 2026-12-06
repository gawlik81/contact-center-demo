# RabbitMQ message goldens

Messages as `Jackson2JsonMessageConverter` (`RabbitMQConfig#jacksonMessageConverter`) puts them on the broker:
`contentType`, `contentEncoding`, the `__TypeId__` header (sender's class name) and the JSON body, for
`agent.status.changed`, `contact.assigned`, `call.incoming` (CallEvent with the nested `@class` of `CustomerCliResult`)
and an `email.*` event. `RabbitToWebSocketRelay` reads most of them as `Map<String,String>` (inferred listener type), so
numbers/ISO strings are coerced to strings there: the "frozen" tests feed these files to the converter like a listener
receives them.

During a rolling deploy old and new instances exchange these messages: a change here (body shape, `__TypeId__`,
trusted-packages behaviour, number vs ISO instants) is a contract change between instances. Note that
`AgentStatusChangedEvent.statusSince` is explicitly an ISO string (`@JsonFormat(STRING)`) while other Instants of the same
message are numbers.
