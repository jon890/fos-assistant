package com.bifos.assistant.hermes.infra.client;

import com.bifos.assistant.hermes.application.dto.ModelProviderLoginPoll;
import com.bifos.assistant.hermes.application.dto.ModelProviderLoginStart;
import com.bifos.assistant.hermes.application.dto.ModelProviderVerification;
import com.bifos.assistant.hermes.application.port.HermesModelProviderLoginClient;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.function.Predicate;
import lombok.NonNull;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * 대시보드 plugin 의 구독 로그인 경로를 부른다.
 *
 * <p>요청과 답에 토큰 원문이 있으므로 예외 메시지와 답 원문을 남기지 않고 예외 종류만 남긴다.
 */
@Component
public class HttpHermesModelProviderLoginClient implements HermesModelProviderLoginClient {
    private static final String LOGINS = "/api/model-provider-logins";
    private static final String VERIFY = "/api/model-provider-credentials/verify";

    private final RestClient client;
    private final String baseUrl;
    private final String token;


    public HttpHermesModelProviderLoginClient(HermesProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout());
        factory.setReadTimeout(properties.readTimeout());
        this.client = RestClient.builder().requestFactory(factory).build();
        this.baseUrl = properties.dashboardBaseUrl().replaceAll("/+$", "");
        this.token = properties.dashboardToken();
    }


    private record StartBody(@NonNull String provider) {
    }

    private record PollBody(@NonNull String provider, @NonNull String login) {
        @Override
        public String toString() {
            return "PollBody[provider=" + provider + "]";
        }
    }

    private record VerifyBody(@NonNull String provider, @NonNull String value, @NonNull String model) {
        @Override
        public String toString() {
            return "VerifyBody[provider=" + provider + ", model=" + model + "]";
        }
    }

    private record VerifyAnswer(ModelProviderVerification outcome) {
    }


    @Override
    public ModelProviderLoginStart start(String provider) {
        return post(LOGINS + "/start", new StartBody(provider), ModelProviderLoginStart.class, HttpHermesModelProviderLoginClient::complete);
    }


    @Override
    public ModelProviderLoginPoll poll(String provider, String login) {
        return post(LOGINS + "/poll", new PollBody(provider, login), ModelProviderLoginPoll.class, HttpHermesModelProviderLoginClient::complete);
    }


    @Override
    public ModelProviderVerification verify(String provider, String accessToken, String model) {
        return post(VERIFY, new VerifyBody(provider, accessToken, model), VerifyAnswer.class, answer -> answer.outcome() != null).outcome();
    }


    private static boolean complete(ModelProviderLoginStart answer) {
        return answer.outcome() != null && (answer.outcome() != ModelProviderLoginStart.Outcome.STARTED
            || answer.userCode() != null && answer.verificationUrl() != null && answer.login() != null
                && positive(answer.intervalSeconds()) && positive(answer.expiresInSeconds()));
    }


    private static boolean complete(ModelProviderLoginPoll answer) {
        return answer.outcome() != null && (answer.outcome() != ModelProviderLoginPoll.Outcome.APPROVED
            || answer.accessToken() != null && answer.refreshToken() != null);
    }


    private static boolean positive(Integer value) {
        return value != null && value > 0;
    }


    private <T> T post(String path, Record body, Class<T> type, Predicate<T> complete) {
        T answer;
        try {
            answer = client.post()
                .uri(baseUrl + path)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(type);
        } catch (RuntimeException ex) {
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "provider login call failed: " + ex.getClass().getSimpleName());
        }
        if (answer == null || !complete.test(answer)) {
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "provider login answer is malformed");
        }
        return answer;
    }
}
