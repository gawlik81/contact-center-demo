package com.contactcenter.api.contact;

import com.contactcenter.api.contact.dto.ContactHandoverDataResponse;
import com.contactcenter.domain.contact.ContactHandoverDataService;
import com.contactcenter.security.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Data the consultant gets with a contact handed over by the IVR or the voicebot (BE-345). */
@RestController
@RequestMapping("/api/contacts/{contactId}/handover-data")
@RequiredArgsConstructor
@Tag(name = "Contacts")
public class ContactHandoverDataController {

    private final ContactHandoverDataService handoverDataService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR', 'AGENT')")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "IVR and voicebot data of a contact",
            description = "200 with the data, 204 when nothing was captured, 403 for an agent the contact is not "
                    + "assigned to, 404 for a contact that does not exist in the tenant.")
    public ResponseEntity<ContactHandoverDataResponse> getHandoverData(@PathVariable UUID contactId) {
        String role = TenantContext.getUserRole();
        boolean privileged = role != null && (role.endsWith("ADMIN") || role.endsWith("SUPERVISOR"));
        return handoverDataService
                .find(contactId, TenantContext.getTenantId(), TenantContext.getUserId(), privileged)
                .map(data -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
                        .body(ContactHandoverDataResponse.from(contactId, data)))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }
}
