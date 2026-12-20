package com.contactcenter.api.customer.dto;

import com.contactcenter.domain.customer.Customer;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Ograniczona odpowiedź {@code GET /api/customers/{id}} dla roli {@code AGENT} (BE-363).
 *
 * <p>Zawiera wyłącznie pola potrzebne na karcie klienta (nazwy pól jak w {@link CustomerResponse},
 * zwracanym agentowi przez listę/wyszukiwanie), bez danych administracyjnych:
 * {@code tenantId}, {@code gdprConsent}, {@code source}, {@code deleted}, {@code createdAt},
 * {@code updatedAt}. Odpowiedź dla ADMIN/SUPERVISOR pozostaje pełnym {@link CustomerResponse}.
 */
public record AgentCustomerResponse(
        UUID customerId,
        String firstName,
        String lastName,
        String externalId,
        List<String> phone,
        List<String> email,
        Map<String, Object> customFields,
        /** Czas ostatniego zakończonego kontaktu – null gdy klient nie ma żadnych kontaktów. */
        Instant lastContactAt
) {

    public static AgentCustomerResponse from(Customer customer, Instant lastContactAt) {
        return new AgentCustomerResponse(
                customer.getCustomerId(),
                customer.getFirstName(),
                customer.getLastName(),
                customer.getExternalId(),
                customer.getPhone() != null ? customer.getPhone() : List.of(),
                customer.getEmail() != null ? customer.getEmail() : List.of(),
                customer.getCustomFields(),
                lastContactAt
        );
    }
}
