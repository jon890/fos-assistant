package com.bifos.assistant.hermes.infra;

import com.bifos.assistant.hermes.application.dto.HermesProfileName;
import com.bifos.assistant.hermes.application.port.HermesDashboardClient;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.application.dto.SoulDocument;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Map;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Hermes 대시보드를 HTTP 로 부른다.
 *
 * <p>대시보드는 사람용 로그인 쿠키를 받지만, Hermes 쪽 plugin 이 경로 몇 개를 {@code
 * Authorization: Bearer} 로 연다. 주소와 토큰은 설정으로만 받는다.
 */
@Component
@Slf4j
public class HttpHermesDashboardClient implements HermesDashboardClient {

    private final RestClient restClient;
    private final String baseUrl;
    private final String token;


    public HttpHermesDashboardClient(HermesProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout());
        factory.setReadTimeout(properties.readTimeout());
        this.restClient = RestClient.builder().requestFactory(factory).build();
        this.baseUrl = stripTrailingSlash(properties.dashboardBaseUrl());
        this.token = properties.dashboardToken();
    }


    @Override
    public void createProfile(String name, String mcpToken) {
        try {
            restClient
                .post()
                .uri(baseUrl + "/api/profiles")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                // 번들 스킬을 심지 않는다. 스킬 설명은 매 대화의 입력에 실리므로 쓰는 스킬만 따로 붙인다.
                .body(Map.of("name", name, "no_skills", true, "mcp_token", mcpToken))
                .retrieve()
                .toBodilessEntity();
        } catch (RestClientException ex) {
            if (isConflict(ex)) {
                throw new ApiException(
                    ErrorCode.HERMES_PROFILE_EXISTS, "this Hermes profile name is already taken", ex);
            }
            log.warn("Hermes profile 을 만들지 못했다 profile={}", name, ex);
            throw HermesCallFailure.of(ex, "could not create the Hermes profile");
        }
    }


    @Override
    public void createJudgeProfile(String name) {
        try {
            restClient
                .post()
                .uri(baseUrl + "/api/profiles")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", name, "no_skills", true, "kind", "judge"))
                .retrieve()
                .toBodilessEntity();
        } catch (RestClientException ex) {
            if (isConflict(ex)) {
                throw new ApiException(ErrorCode.HERMES_PROFILE_EXISTS, "this Hermes profile name is already taken", ex);
            }
            log.warn("판정 profile 을 만들지 못했다 profile={}", name, ex);
            throw HermesCallFailure.of(ex, "could not create the judge profile");
        }
    }


    @Override
    public Optional<Boolean> judgeReadiness(String name) {
        requireValidProfileName(name);
        try {
            JudgeReadiness readiness = restClient
                .get()
                .uri(baseUrl + "/api/profiles/{name}/judge-readiness", name)
                .header("Authorization", "Bearer " + token)
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .body(JudgeReadiness.class);
            return Optional.of(readiness != null && Boolean.TRUE.equals(readiness.ready()));
        } catch (HttpClientErrorException.NotFound ex) {
            return Optional.empty();
        } catch (RestClientException ex) {
            log.warn("판정 profile 의 준비를 읽지 못했다 profile={}", name, ex);
            throw HermesCallFailure.of(ex, "could not read the judge profile readiness");
        }
    }


    /** 판정 profile 준비 확인의 응답이다. */
    private record JudgeReadiness(Integer version, Boolean ready) {
    }


    @Override
    public void putEnv(String profile, String key, String value) {
        try {
            restClient
                .put()
                .uri(baseUrl + "/api/env")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("profile", profile, "key", key, "value", value))
                .retrieve()
                .toBodilessEntity();
        } catch (RestClientException ex) {
            // 값은 적지 않는다. key 이름까지만 남겨도 어느 항목에서 걸렸는지 알 수 있다.
            log.warn("Hermes profile 의 환경 값을 쓰지 못했다 profile={} key={}", profile, key, ex);
            throw HermesCallFailure.of(ex, "could not write the profile environment");
        }
    }


    @Override
    public void deleteProfile(String name) {
        try {
            restClient
                .delete()
                .uri(baseUrl + "/api/profiles/{name}", name)
                .header("Authorization", "Bearer " + token)
                .retrieve()
                .toBodilessEntity();
        } catch (HttpClientErrorException.NotFound ex) {
            // 대시보드 plugin 은 없는 profile 에 404 를 준다. 이미 지운 것이므로 할 일이 끝났다.
            log.info("지우려던 Hermes profile 이 이미 없다 profile={}", name);
        } catch (RestClientException ex) {
            log.warn("Hermes profile 을 지우지 못했다 profile={}", name, ex);
            throw HermesCallFailure.of(ex, "could not remove the Hermes profile");
        }
    }


    @Override
    public SoulDocument readSoul(String profileName) {
        requireValidProfileName(profileName);
        try {
            SoulDocument soul = restClient
                .get()
                .uri(baseUrl + "/api/profiles/{name}/soul", profileName)
                .header("Authorization", "Bearer " + token)
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .body(SoulDocument.class);
            if (soul == null) {
                // 아직 쓰지 않은 성격은 `exists=false` 인 본문으로 온다. 본문이 통째로 비어 오는 것은
                // 그것과 다른 계약 위반이라서 「성격이 없다」로 바꾸지 않고 실패로 올린다.
                log.warn("Hermes 대시보드가 SOUL.md 응답 본문을 주지 않았다 profile={}", profileName);
                throw HermesCallFailure.of(
                    new RestClientException("the dashboard returned an empty SOUL.md body"),
                    "could not read the persona of this profile");
            }
            return soul;
        } catch (RestClientException ex) {
            log.warn("Hermes profile 의 SOUL.md 를 읽지 못했다 profile={}", profileName, ex);
            throw HermesCallFailure.of(ex, "could not read the persona of this profile");
        }
    }


    @Override
    public void putSoul(String profileName, String content) {
        requireValidProfileName(profileName);
        try {
            restClient
                .put()
                .uri(baseUrl + "/api/profiles/{name}/soul", profileName)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("content", content))
                .retrieve()
                .toBodilessEntity();
        } catch (RestClientException ex) {
            // 본문은 적지 않는다. 사람이 쓴 글이라 로그에 남기지 않는다.
            log.warn("Hermes profile 의 SOUL.md 를 쓰지 못했다 profile={}", profileName, ex);
            throw HermesCallFailure.of(ex, "could not write the persona of this profile");
        }
    }


    /**
     * profile 이름이 규칙에 맞는지 보고 아니면 거절한다.
     *
     * <p>{@code RestClient.uri(template, var)} 는 기본 인코딩에서 {@code /} 를 {@code %2F} 로 바꾸므로
     * 이 검사가 없어도 경로를 벗어나지는 않는다. 검사를 두는 것은 대시보드에 닿기 전에 거절해 헛된
     * 호출을 없애기 위해서다.
     */
    private static void requireValidProfileName(String profileName) {
        if (!HermesProfileName.isValid(profileName)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "profile name is not a valid Hermes profile");
        }
    }


    /**
     * 그 이름이 이미 쓰이고 있다는 응답인지 본다.
     *
     * <p>대시보드가 이 경우에 무엇을 돌려주는지는 홈서버에서 확인하지 못했다. 409 만 이 뜻으로 읽고
     * 나머지는 Hermes 에 닿지 못한 것과 같이 다룬다. 다른 상태 코드가 오면 만들기가 실패했다는 것은
     * 그대로 드러나고, 이미 있다는 것만 덜 정확하게 보인다.
     */
    private static boolean isConflict(RestClientException ex) {
        return ex instanceof RestClientResponseException response
            && response.getStatusCode().value() == HttpStatus.CONFLICT.value();
    }


    private static String stripTrailingSlash(String url) {
        if (url == null) {
            return "";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
