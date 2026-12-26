package com.bifos.assistant.hermes.infra;

import com.bifos.assistant.hermes.application.dto.HermesProfileName;
import com.bifos.assistant.hermes.application.port.HermesDashboardClient;
import com.bifos.assistant.hermes.application.port.HermesRequestRejected;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.application.dto.SoulDocument;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Duration;
import java.util.List;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Hermes 대시보드를 HTTP 로 부른다.
 *
 * <p>대시보드는 사람용 로그인 쿠키를 받지만, Hermes 쪽 plugin 이 경로 몇 개를 {@code
 * Authorization: Bearer} 로 연다. 주소와 토큰은 설정으로만 받는다.
 */
@Component
@Slf4j
public class HttpHermesDashboardClient implements HermesDashboardClient {

    /** 이름이 이미 쓰일 때 Hermes 가 400 응답의 {@code detail} 에 넣는 문장의 일부다. */
    private static final String NAME_TAKEN_DETAIL = "already exists";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RestClient restClient;
    /** 만들기만 응답 한도가 길다. */
    private final RestClient createClient;
    private final String baseUrl;
    private final String token;


    public HttpHermesDashboardClient(HermesProperties properties) {
        this.restClient = restClient(properties.connectTimeout(), properties.readTimeout());
        this.createClient = restClient(properties.connectTimeout(), properties.profileCreateTimeout());
        this.baseUrl = stripTrailingSlash(properties.dashboardBaseUrl());
        this.token = properties.dashboardToken();
    }


    private static RestClient restClient(Duration connectTimeout, Duration readTimeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);
        return RestClient.builder().requestFactory(factory).build();
    }


    /** {@code GET /api/profiles} 의 응답에서 이름만 읽는다. */
    private record ProfileList(List<ProfileName> profiles) {
    }

    private record ProfileName(String name) {
    }

    /** {@code POST /api/profiles} 의 본문이다. */
    private record CreateProfileBody(
        @NonNull String name, @JsonProperty("no_skills") boolean noSkills, @NonNull @JsonProperty("mcp_token") String mcpToken) {
        @Override
        public String toString() {
            return "CreateProfileBody[name=" + name + "]";
        }
    }

    /** {@code PUT /api/profiles/{name}/soul} 의 본문이다. 사람이 쓴 글이라 문자열 표현에 넣지 않는다. */
    private record SoulBody(@NonNull String content) {
        @Override
        public String toString() {
            return "SoulBody[값 생략]";
        }
    }


    @Override
    public boolean profileExists(String name) {
        try {
            ProfileList list = restClient
                .get()
                .uri(baseUrl + "/api/profiles")
                .header("Authorization", "Bearer " + token)
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .body(ProfileList.class);
            if (list == null || list.profiles() == null) {
                // 읽지 못한 목록을 비었다고 보면 있는 profile 을 없다고 판단한다.
                throw new RestClientException("the dashboard returned no profile list");
            }
            return list.profiles().stream().anyMatch(profile -> name.equals(profile.name()));
        } catch (RestClientException ex) {
            log.warn("Hermes profile 목록을 읽지 못했다 profile={}", name, ex);
            throw HermesCallFailure.of(ex, "could not read the Hermes profiles");
        }
    }


    @Override
    public void createProfile(String name, String mcpToken) {
        try {
            createClient
                .post()
                .uri(baseUrl + "/api/profiles")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                // 번들 스킬을 심지 않는다. 스킬 설명은 매 대화의 입력에 실리므로 쓰는 스킬만 따로 붙인다.
                .body(new CreateProfileBody(name, true, mcpToken))
                .retrieve()
                .toBodilessEntity();
        } catch (RestClientException ex) {
            if (ex instanceof RestClientResponseException response && isNameTaken(response)) {
                throw new HermesRequestRejected(
                    ErrorCode.HERMES_PROFILE_EXISTS, "this Hermes profile name is already taken", response);
            }
            log.warn("Hermes profile 을 만들지 못했다 profile={}", name, ex);
            throw HermesCallFailure.ofDistinguishingRejection(ex, "could not create the Hermes profile");
        }
    }


    @Override
    public void putEnv(String profile, String key, String value) {
        try {
            restClient
                .put()
                .uri(baseUrl + "/api/env")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ProfileEnvBody(profile, key, value))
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
                .body(new SoulBody(content))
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
     * <p>Hermes 는 이 경우에 409 가 아니라 400 을 주고 {@code detail} 에 까닭을 문장으로 적는다. 이름 규칙 위반도 400 이라 문장으로
     * 구분한다. 문장이 바뀌면 다른 거절과 같은 오류로 보일 뿐이고, 만들지 않았다는 판정은 상태 코드로 하므로 달라지지 않는다.
     */
    private static boolean isNameTaken(RestClientResponseException response) {
        int status = response.getStatusCode().value();
        if (status == HttpStatus.CONFLICT.value()) {
            return true;
        }
        if (status != HttpStatus.BAD_REQUEST.value()) {
            return false;
        }
        try {
            JsonNode body = JSON.readTree(response.getResponseBodyAsString());
            JsonNode detail = body == null ? null : body.get("detail");
            return detail != null && detail.isTextual() && detail.asText().contains(NAME_TAKEN_DETAIL);
        } catch (JacksonException ex) {
            return false;
        }
    }


    private static String stripTrailingSlash(String url) {
        if (url == null) {
            return "";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
