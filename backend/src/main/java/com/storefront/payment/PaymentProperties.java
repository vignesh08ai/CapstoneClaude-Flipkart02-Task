package com.storefront.payment;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code storefront.payment.*}.
 *
 * @param timeout how long the gateway may take before the payment counts as failed (3 s, design review F-1)
 */
@ConfigurationProperties(prefix = "storefront.payment")
public record PaymentProperties(@DefaultValue("3s") Duration timeout) {
}
