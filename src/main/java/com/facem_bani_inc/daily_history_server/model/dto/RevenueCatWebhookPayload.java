package com.facem_bani_inc.daily_history_server.model.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record RevenueCatWebhookPayload(
        @JsonProperty("event") RevenueCatEvent event
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RevenueCatEvent(
            @JsonProperty("type") String type,
            @JsonProperty("app_user_id") String appUserId,
            @JsonProperty("transferred_from") List<String> transferredFrom,
            @JsonProperty("transferred_to") List<String> transferredTo,
            @JsonProperty("id") String id,
            @JsonProperty("environment") String environment,
            @JsonProperty("store") String store,
            @JsonProperty("product_id") String productId,
            @JsonProperty("country_code") String countryCode,
            @JsonProperty("cancel_reason") String cancelReason,
            @JsonProperty("price") Double price,
            @JsonProperty("tax_percentage") Double taxPercentage,
            @JsonProperty("commission_percentage") Double commissionPercentage,
            @JsonProperty("event_timestamp_ms") Long eventTimestampMs,
            @JsonProperty("expiration_at_ms") Long expirationAtMs
    ) {}
}
