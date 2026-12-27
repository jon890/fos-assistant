package com.bifos.assistant.hermes.infra.client;

import com.bifos.assistant.hermes.application.dto.ModelProviderCredentialWrite;
import com.bifos.assistant.hermes.application.port.HermesModelProviderCredentialClient;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Objects;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * 대시보드 plugin 의 {@code PUT}, {@code DELETE /api/model-provider-credentials} 를 부른다.
 *
 * <p>요청 본문에 토큰 원문이 있으므로 예외 메시지와 응답 원문을 남기지 않고 예외 종류만 남긴다.
 */
@Component
@Slf4j
public class HttpHermesModelProviderCredentialClient implements HermesModelProviderCredentialClient {
    /** 사진 판정이 원본 그대로 넘긴다는 뜻으로 주는 {@code mode} 다. */
    private static final String NATIVE_MODE = "native";
    private static final String PATH = "/api/model-provider-credentials";

    private final RestClient client;
    private final String baseUrl;
    private final String token;


    public HttpHermesModelProviderCredentialClient(HermesProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout());
        factory.setReadTimeout(properties.readTimeout());
        this.client = RestClient.builder().requestFactory(factory).build();
        this.baseUrl = properties.dashboardBaseUrl().replaceAll("/+$", "");
        this.token = properties.dashboardToken();
    }


    @Override
    public ModelProviderCredentialWrite putCredential(String profile, String provider, String value, String revision) {
        return put(new WriteBody(profile, provider, value, revision, null));
    }


    @Override
    public ModelProviderCredentialWrite putCredential(
        String profile, String provider, String value, String revision, List<String> models) {
        return put(new WriteBody(profile, provider, value, revision, Objects.requireNonNull(models)));
    }


    /** 쓰기의 본문이다. {@code models} 는 새 plugin 만 받으므로 있을 때만 싣는다. 토큰 원문은 문자열 표현에 넣지 않는다. */
    private record WriteBody(
        @NonNull String profile, @NonNull String provider, @NonNull String value, @NonNull String revision,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<String> models) {
        @Override
        public String toString() {
            return "WriteBody[profile=" + profile + ", provider=" + provider + "]";
        }
    }

    private record DeleteBody(@NonNull String profile, @NonNull String provider) {
    }

    private record ImageCheckBody(@NonNull String profile, @NonNull String provider, @NonNull String model) {
    }


    private ModelProviderCredentialWrite put(WriteBody request) {
        JsonNode body;
        try {
            body = client.put()
                .uri(baseUrl + PATH)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(JsonNode.class);
        } catch (RuntimeException ex) {
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "provider credential write failed: " + ex.getClass().getSimpleName());
        }
        JsonNode changed = body == null ? null : body.get("changed");
        JsonNode refused = body == null ? null : body.get("refused");
        if (changed == null || !changed.isBoolean() || refused == null || !refused.isBoolean()) {
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "provider credential write answer is malformed");
        }
        JsonNode reason = body.get("reason");
        return new ModelProviderCredentialWrite(
            changed.booleanValue(), refused.booleanValue(), reason != null && reason.isString() ? reason.asText() : null);
    }


    @Override
    public void deleteCredential(String profile, String provider) {
        try {
            client.method(HttpMethod.DELETE)
                .uri(baseUrl + PATH)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new DeleteBody(profile, provider))
                .retrieve()
                .toBodilessEntity();
        } catch (RuntimeException ex) {
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "provider credential delete failed: " + ex.getClass().getSimpleName());
        }
    }


    @Override
    public boolean allowsNativeImages(String profile, String provider, String model) {
        try {
            JsonNode body = client.post()
                .uri(baseUrl + PATH + "/image-check")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ImageCheckBody(profile, provider, model))
                .retrieve()
                .body(JsonNode.class);
            return body != null && NATIVE_MODE.equals(body.path("mode").asText())
                && body.path("supportsVision").isBoolean() && body.path("supportsVision").booleanValue();
        } catch (RuntimeException ex) {
            log.warn("개인 구독 실행의 사진 판정을 읽지 못했다 kind={}", ex.getClass().getSimpleName());
            return false;
        }
    }
}
