package com.bifos.assistant.chat.artifact.config;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** 결과물 주소 다운로드에 허용할 호스트와 제한 시간을 정한다. */
@Validated
@ConfigurationProperties(prefix = "assistant.artifact.source")
public record ArtifactSourceProperties(
    @NotNull List<String> allowedHosts, Duration connectTimeout, Duration readTimeout, Duration totalTimeout) {

    public ArtifactSourceProperties {
        allowedHosts = allowedHosts == null ? null : checkedHosts(allowedHosts);
        requirePositive("connect-timeout", connectTimeout);
        requirePositive("read-timeout", readTimeout);
        requirePositive("total-timeout", totalTimeout);
    }


    private static List<String> checkedHosts(List<String> hosts) {
        for (String host : hosts) {
            if (host == null
                || host.matches("\\d+\\.\\d+\\.\\d+\\.\\d+")
                || !host.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+")
                || !host.equals(host.toLowerCase(Locale.ROOT))) {
                throw new IllegalStateException(
                    "assistant.artifact.source.allowed-hosts must contain lowercase ASCII DNS names");
            }
        }
        return List.copyOf(hosts);
    }


    private static void requirePositive(String name, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalStateException("assistant.artifact.source." + name + " must be positive");
        }
    }
}
