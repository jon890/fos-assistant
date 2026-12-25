package com.bifos.assistant.testsupport;

import com.bifos.assistant.hermes.config.HermesProperties;
import java.time.Duration;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 주소와 한도 일부만 주고 나머지는 {@code application.yml} 의 값으로 {@link HermesProperties} 를 만든다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TestHermesProperties {

    /** 한도는 모두 {@code application.yml} 의 값을 쓴다. */
    public static HermesProperties of(String profileKeyDir, String dashboardBaseUrl, String dashboardToken, String sharedListenerBaseUrl) {
        HermesProperties settings = ApplicationSettings.of(HermesProperties.class);
        return of(profileKeyDir, dashboardBaseUrl, dashboardToken, sharedListenerBaseUrl,
            settings.pollInterval(), settings.runTimeout(), settings.connectTimeout(), settings.readTimeout());
    }


    /** 사람이 기다리지 않는 실행과 profile 만들기의 한도만 {@code application.yml} 의 값을 쓴다. */
    public static HermesProperties of(
        String profileKeyDir,
        String dashboardBaseUrl,
        String dashboardToken,
        String sharedListenerBaseUrl,
        Duration pollInterval,
        Duration runTimeout,
        Duration connectTimeout,
        Duration readTimeout) {
        HermesProperties settings = ApplicationSettings.of(HermesProperties.class);
        return new HermesProperties(profileKeyDir, dashboardBaseUrl, dashboardToken, sharedListenerBaseUrl, pollInterval, runTimeout,
            connectTimeout, readTimeout, settings.backgroundRunTimeout(), settings.profileCreateTimeout());
    }
}
