package com.bifos.assistant.browser.docker.infra;

import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.HostedBrowser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;

/**
 * 브라우저 컨테이너를 만들고 켜고 멈추고 지운다. 브라우저 전용 Docker socket proxy 를 부른다. 경로는 버전 접두사 없는 Docker Engine API 다.
 *
 * <p>생성 본문의 규칙은 proxy 가 강제한다. 여기서는 그 규칙에 맞는 본문만 만든다. {@code Entrypoint}, {@code Cmd},
 * {@code Env}, 이름은 보내지 않는다. 실패는 상태 코드만 로그에 남기고 응답 본문은 남기지 않는다.
 *
 * <p>proxy 에 닿지 못했거나 답을 받지 못하면 {@link ErrorCode#BROWSER_UNAVAILABLE} 이다. 변경 요청은 이미 처리됐을 수 있어 여기서 다시 보내지 않는다. 켜진 수가 상한에
 * 이르렀거나 메모리가 모자라 만들기나 켜기를 거절했으면 {@link ErrorCode#BROWSER_CAPACITY} 다.
 */
@Slf4j
@Component
public class DockerProxyBrowserRuntime {

    /** 모든 브라우저 컨테이너에 붙는 라벨이다. 목록은 이 라벨로 거른다. */
    static final String BROWSER_LABEL = "fos-browser";
    /** 컨테이너 주인의 프로필 키를 적는 라벨이다. */
    static final String USER_LABEL = "fos-browser-user";

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    /** 멈추기는 컨테이너가 끝나기를 10초까지 기다린다. 그보다 넉넉히 둔다. */
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(30);

    private static final long MIB = 1024L * 1024L;
    private static final double NANOS_PER_CPU = 1_000_000_000d;
    private static final int NOT_FOUND = 404;
    private static final int FORBIDDEN = 403;
    /** 상한이나 메모리 부족으로 거절한 답의 {@code reason} 이다. */
    private static final String CAPACITY_REASON = "capacity";
    private static final String LABEL_FILTER = "{\"label\":[\"" + BROWSER_LABEL + "=1\"]}";

    private final LiveProperties<BrowserProperties> properties;
    private final DockerServiceRoutes routes;
    private final RestClient client;


    @Autowired
    public DockerProxyBrowserRuntime(LiveProperties<BrowserProperties> properties, DockerServiceRoutes routes) {
        this(properties, routes, RestClient.builder().requestFactory(requestFactory()));
    }


    DockerProxyBrowserRuntime(LiveProperties<BrowserProperties> properties, DockerServiceRoutes routes, RestClient.Builder builder) {
        this.properties = properties;
        this.routes = routes;
        this.client = builder.build();
    }


    /** 그 프로필로 컨테이너를 만든다. 켜지는 않는다. */
    public BrowserRef create(String profileKey) {
        JsonNode body = call(
            "create",
            () -> client.post()
                .uri(path("/containers/create"))
                .body(createBody(profileKey))
                .retrieve()
                .body(JsonNode.class));
        String id = body == null ? "" : body.path("Id").asString("");
        if (id.isBlank()) {
            throw new IllegalStateException("browser proxy create returned no container id");
        }
        return new BrowserRef(id);
    }


    public void start(BrowserRef browser) {
        call(
            "start",
            () -> client.post()
                .uri(path("/containers/{id}/start"), browser.value())
                .retrieve()
                .toBodilessEntity());
    }


    /** 멈춘다. 이미 멈췄거나 없어도 성공이다. */
    public void stop(BrowserRef browser) {
        ignoringMissing(
            "stop",
            () -> client.post()
                .uri(path("/containers/{id}/stop?t=10"), browser.value())
                .retrieve()
                .toBodilessEntity());
    }


    /** 지운다. 없어도 성공이다. */
    public void remove(BrowserRef browser) {
        ignoringMissing(
            "remove",
            () -> client.delete()
                .uri(path("/containers/{id}?force=1"), browser.value())
                .retrieve()
                .toBodilessEntity());
        routes.forget(browser);
    }


    /**
     * 컨테이너를 한 번 물어 읽고, 찾은 망 주소를 보관한다. 컨테이너가 없거나 주소가 없으면 보관한 주소도 지운다.
     *
     * <p>생성 본문의 {@code Image} 는 inspect 의 {@code Config.Image} 로 그대로 돌아온다. 태그가 다른 이미지로 옮겨 가도 글은 그대로다. 끝난 컨테이너는
     * Docker 가 {@code exited} 나 {@code dead} 로 보여 준다. 그 밖의 상태는 아직 끝나지 않은 것이다.
     *
     * @return 컨테이너가 없으면 비어 있다
     */
    public Optional<ContainerView> look(BrowserRef browser) {
        BrowserProperties settings = properties.current();
        Optional<JsonNode> found = inspect(browser);
        String ip = found.map(body -> body.path("NetworkSettings").path("Networks").path(settings.network()).path("IPAddress").asString(""))
            .orElse("");
        if (ip.isBlank()) {
            routes.forget(browser);
        } else {
            routes.found(browser, ip, settings.cdpPort());
        }
        return found.map(body -> {
            JsonNode state = body.path("State");
            String image = body.path("Config").path("Image").asString("");
            return new ContainerView(
                ContainerState.of(state.path("Status")).ended() ? state.path("ExitCode").asInt(-1) : null, image.isBlank() ? null : image, !ip.isBlank());
        });
    }


    /** 주소를 새로 물어 보관한다. 컨테이너가 없거나 브라우저 망의 주소가 없으면 거짓이다. */
    public final boolean locate(BrowserRef browser) {
        return look(browser).filter(ContainerView::routable).isPresent();
    }


    /** 그 컨테이너를 만들 때 쓴 이미지 태그다. 컨테이너가 없거나 읽지 못하면 비어 있다. */
    public final Optional<String> image(BrowserRef browser) {
        return look(browser).map(ContainerView::image);
    }


    /** 그 컨테이너가 끝났으면 종료 코드다. 돌고 있거나 없으면 비어 있다. */
    public final OptionalInt exitCode(BrowserRef browser) {
        return look(browser).map(ContainerView::exitCode).map(OptionalInt::of).orElseGet(OptionalInt::empty);
    }


    /** 브라우저 라벨이 붙은 컨테이너를 꺼진 것까지 모두 돌려준다. 묻기 전에 주소를 보관했는데 켜져 있지 않은 컨테이너의 주소는 지운다. */
    public List<HostedBrowser> list() {
        // 묻는 사이에 켜진 컨테이너의 주소를 지우지 않으려고 묻기 전의 것만 견준다
        Set<BrowserRef> before = routes.known();
        URI uri = UriComponentsBuilder.fromUriString(path("/containers/json"))
            .queryParam("all", "1")
            .queryParam("filters", "{filters}")
            .encode()
            .buildAndExpand(LABEL_FILTER)
            .toUri();
        JsonNode body = call("list", () -> client.get().uri(uri).retrieve().body(JsonNode.class));
        List<HostedBrowser> containers = new ArrayList<>();
        if (body == null || !body.isArray()) {
            return containers;
        }
        for (JsonNode node : body) {
            String key = node.path("Labels").path(USER_LABEL).asString("");
            containers.add(new HostedBrowser(
                new BrowserRef(node.path("Id").asString("")),
                key.isBlank() ? null : key,
                ContainerState.of(node.path("State")) == ContainerState.RUNNING));
        }
        Set<BrowserRef> running = containers.stream().filter(HostedBrowser::running).map(HostedBrowser::browser).collect(Collectors.toSet());
        before.stream().filter(browser -> !running.contains(browser)).forEach(routes::forget);
        return containers;
    }


    /** proxy 정책과 맞춘 생성 본문이다. 칸의 순서는 뜻이 없다. */
    private CreateBody createBody(String profileKey) {
        BrowserProperties settings = properties.current();
        long memory = settings.memoryMb() * MIB;
        String bind = trimSlash(settings.profileHostRoot()) + "/" + profileKey + ":" + settings.profileMount() + ":rw";
        HostConfig host = new HostConfig(List.of(bind), settings.network(), memory, memory, Math.round(settings.cpu() * NANOS_PER_CPU),
            settings.pidsLimit(), settings.shmMb() * MIB, List.of("ALL"), List.of("no-new-privileges"), true, new RestartPolicy("no"));
        return new CreateBody(settings.image(), Map.of(BROWSER_LABEL, "1", USER_LABEL, profileKey), host);
    }


    /** 컨테이너 생성 요청이다. 칸 이름은 Docker Engine API 의 것이다. */
    private record CreateBody(@JsonProperty("Image") String image, @JsonProperty("Labels") Map<String, String> labels,
        @JsonProperty("HostConfig") HostConfig hostConfig) {
    }

    private record HostConfig(@JsonProperty("Binds") List<String> binds, @JsonProperty("NetworkMode") String networkMode, @JsonProperty("Memory") long memory,
        @JsonProperty("MemorySwap") long memorySwap, @JsonProperty("NanoCpus") long nanoCpus, @JsonProperty("PidsLimit") int pidsLimit,
        @JsonProperty("ShmSize") long shmSize, @JsonProperty("CapDrop") List<String> capDrop, @JsonProperty("SecurityOpt") List<String> securityOpt,
        @JsonProperty("Init") boolean init, @JsonProperty("RestartPolicy") RestartPolicy restartPolicy) {
    }

    private record RestartPolicy(@JsonProperty("Name") String name) {
    }

    /** proxy 가 거절한 답에서 읽는 칸이다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Refusal(String reason) {
    }

    /** Docker 가 알린 컨테이너 상태다. 여기서 가르지 않는 상태는 {@code OTHER} 다. */
    private enum ContainerState {
        RUNNING,
        EXITED,
        DEAD,
        OTHER;


        static ContainerState of(JsonNode state) {
            return switch (state.asString("")) {
                case "running" -> RUNNING;
                case "exited" -> EXITED;
                case "dead" -> DEAD;
                default -> OTHER;
            };
        }


        boolean ended() {
            return this == EXITED || this == DEAD;
        }
    }


    /** 그 컨테이너의 inspect 본문이다. proxy 가 그 컨테이너를 모르면 비어 있다. */
    private Optional<JsonNode> inspect(BrowserRef browser) {
        try {
            return Optional.ofNullable(call(
                "inspect",
                () -> client.get()
                    .uri(path("/containers/{id}/json"), browser.value())
                    .retrieve()
                    .body(JsonNode.class)));
        } catch (MissingContainer ex) {
            return Optional.empty();
        }
    }


    private String path(String path) {
        String base = properties.current().proxyUrl();
        if (base == null || base.isBlank()) {
            throw new IllegalStateException("assistant.browser.proxy-url is not configured");
        }
        return trimSlash(base) + path;
    }


    private void ignoringMissing(String action, Supplier<?> request) {
        try {
            call(action, request);
        } catch (MissingContainer ex) {
            log.debug("browser container already gone action={}", action);
        }
    }


    private static <T> T call(String action, Supplier<T> request) {
        try {
            return request.get();
        } catch (HttpClientErrorException ex) {
            if (ex.getStatusCode().value() == NOT_FOUND) {
                throw new MissingContainer(action);
            }
            if (outOfCapacity(ex)) {
                log.info("browser proxy has no capacity action={}", action);
                throw new ApiException(ErrorCode.BROWSER_CAPACITY, "too many browsers are running");
            }
            throw failed(action, ex);
        } catch (RestClientResponseException ex) {
            throw failed(action, ex);
        } catch (RestClientException ex) {
            throw unanswered(action, ex);
        }
    }


    /**
     * 응답을 받지 못한 실패를 옮긴다. 연결하지 못했으면 요청이 닿지 않은 것이 확실하고, 그 밖(시간 초과, 도중에 끊김)은 처리됐을 수 있어 글과 로그에서 나눈다.
     * 연결 시간 초과는 읽기 시간 초과와 같은 예외라 처리됐을 수 있는 쪽에 둔다. 원래 예외는 메시지에 proxy 주소가 있어 원인으로 붙이지 않는다.
     */
    private static RuntimeException unanswered(String action, RestClientException ex) {
        if (!(ex.getMostSpecificCause() instanceof IOException cause)) {
            return ex;
        }
        boolean reached = !(cause instanceof ConnectException || cause instanceof NoRouteToHostException || cause instanceof UnknownHostException);
        log.warn("browser proxy {} action={} kind={}", reached ? "did not answer" : "unreachable", action, cause.getClass().getSimpleName());
        return new ApiException(ErrorCode.BROWSER_UNAVAILABLE, reached
            ? "the browser manager did not answer and the request may have been carried out, try again shortly"
            : "the browser is temporarily unavailable, try again shortly");
    }


    /** 켜진 수가 상한에 이르렀거나 메모리가 모자라 거절했는지 본다. 403 이어도 본문에 그 표시가 없으면 기다려도 풀리지 않는 거절이다. */
    private static boolean outOfCapacity(HttpClientErrorException ex) {
        if (ex.getStatusCode().value() != FORBIDDEN) {
            return false;
        }
        try {
            Refusal refusal = ex.getResponseBodyAs(Refusal.class);
            return refusal != null && CAPACITY_REASON.equals(refusal.reason());
        } catch (RuntimeException unreadable) {
            return false;
        }
    }


    private static IllegalStateException failed(String action, RestClientResponseException ex) {
        int status = ex.getStatusCode().value();
        log.warn("browser proxy request failed action={} status={}", action, status);
        return new IllegalStateException("browser proxy " + action + " failed with status " + status);
    }


    private static String trimSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }


    private static BufferingClientHttpRequestFactory requestFactory() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT);
        factory.setReadTimeout(READ_TIMEOUT);
        return new BufferingClientHttpRequestFactory(factory);
    }


    /** proxy 가 그 컨테이너를 모른다고 답했다. 멈추기와 지우기에서는 성공으로 본다. */
    private static final class MissingContainer extends RuntimeException {

        MissingContainer(String action) {
            super("browser container not found action=" + action, null, false, false);
        }
    }
}
