package com.eshwarakhilesh.holdfast;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("holdfast")
public record HoldfastProperties(
    Duration holdTime,
    Duration paymentTimeout,
    boolean simulationsEnabled,
    int maxSignInAttempts,
    Duration signInWindow) {}
