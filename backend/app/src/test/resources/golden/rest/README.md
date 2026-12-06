# REST goldens

Responses produced by the real MVC converter chain with the production `ObjectMapper` (Spring Boot auto-configured from
`spring.jackson.*` in `application.yml`): login response, `ContactResponse`, `CampaignResponse`, `AgentReportRow`
(LocalDate) and the RFC 7807 `validation-failed` body of `GlobalExceptionHandler` (the dynamic `timestamp` is checked
for its ISO-8601 string shape only; the file holds a placeholder).

Pinned on purpose: ISO instants with fractional seconds as `Instant.toString()` prints them, `yyyy-MM-dd` dates,
omission of null fields and of null values inside `Map<String,Object>`, ProblemDetail field set.

A change here is a contract change: the Angular frontend (and any API client) must approve it.
