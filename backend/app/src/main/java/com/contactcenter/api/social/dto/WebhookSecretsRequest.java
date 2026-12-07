package com.contactcenter.api.social.dto;

import jakarta.validation.constraints.Size;

/**
 * BE-299: write-only request setting the Meta webhook secrets of an integration.
 *
 * <p>Semantics per field: {@code null} = leave unchanged, empty string = clear, otherwise set
 * (encrypted AES-256-GCM before persisting). Values are never returned by any endpoint.
 *
 * @param appSecret   Meta App Secret (key of the X-Hub-Signature-256 HMAC)
 * @param verifyToken token compared with {@code hub.verify_token} on the subscription GET
 */
public record WebhookSecretsRequest(
        @Size(max = 512, message = "appSecret może mieć maksymalnie 512 znaków")
        String appSecret,

        @Size(max = 512, message = "verifyToken może mieć maksymalnie 512 znaków")
        String verifyToken
) {

    @Override
    public String toString() {
        return "WebhookSecretsRequest[appSecret=***, verifyToken=***]";
    }
}
