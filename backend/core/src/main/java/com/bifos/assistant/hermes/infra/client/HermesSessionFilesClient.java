package com.bifos.assistant.hermes.infra.client;

import com.bifos.assistant.hermes.application.dto.HermesProfileName;
import com.bifos.assistant.hermes.config.HermesProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * session 하나의 Hermes 기록 파일과 요청 덤프를 대시보드 plugin 으로 지운다(docs/features/browser/in-chat-login/design.md 의 「실패와 일관성」).
 * Hermes 의 session 지우기({@code DELETE /api/sessions/{id}})가 남기는 파일이다. 예외를 던지지 않고, 지웠는지만 돌려준다. 로그에 session 값을 넣지 않는다.
 */
@Component
@Slf4j
public class HermesSessionFilesClient {
    private final RestClient client;
    private final String baseUrl;
    private final String token;


    public HermesSessionFilesClient(HermesProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout());
        factory.setReadTimeout(properties.readTimeout());
        client = RestClient.builder().requestFactory(factory).build();
        baseUrl = properties.dashboardBaseUrl().replaceAll("/+$", "");
        token = properties.dashboardToken();
    }


    /** 지웠으면(지울 파일이 없었던 것 포함) 참이다. 입구가 없는 옛 plugin, 거절, 닿지 못함은 거짓이고 부르는 쪽이 나중에 다시 지운다. */
    public boolean delete(String profile, String sessionId) {
        if (!HermesProfileName.isValid(profile) || sessionId == null || sessionId.isBlank()) {
            return false;
        }
        try {
            client.delete()
                .uri(baseUrl + "/api/profiles/{profile}/sessions/{sessionId}/files", profile, sessionId)
                .header("Authorization", "Bearer " + token)
                .retrieve()
                .toBodilessEntity();
            return true;
        } catch (HttpClientErrorException ex) {
            log.warn("session 기록 파일 지우기가 거절됐다 status={} profile={}", ex.getStatusCode().value(), profile);
            return false;
        } catch (RuntimeException ex) {
            // 예외 본문에는 주소와 응답 본문이 섞일 수 있어 종류만 남긴다
            log.warn("session 기록 파일을 지우지 못했다 error={} profile={}", ex.getClass().getSimpleName(), profile);
            return false;
        }
    }
}
