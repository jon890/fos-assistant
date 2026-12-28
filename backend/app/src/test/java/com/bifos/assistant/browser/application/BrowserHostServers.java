package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.service.domain.LoginCipher;
import com.bifos.assistant.browser.service.domain.ServiceKeys;
import com.bifos.assistant.browser.service.domain.ServiceOperation;
import com.bifos.assistant.browser.service.domain.ServiceSignature;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Docker 프록시와 컨테이너 안의 브라우저 서비스를 흉내 내는 HTTP 서버 둘이다. 받은 요청을 한 줄기 기록에 차례대로 적는다.
 *
 * <p>프록시 요청은 {@code create}, {@code start c1}, {@code inspect c1} 처럼, 서비스 요청은 {@code c1 ready} 처럼 적는다. 요청 사이에 프로필 폴더나
 * 열쇠 파일이 생기거나 없어졌으면 그 줄도 사이에 적는다. 컨테이너는 이미지의 시작 스크립트처럼 켤 때 열쇠 파일을 읽고, 서비스는 서명이 맞는 열쇠로 어느
 * 컨테이너에 온 요청인지 가린다.
 */
public final class BrowserHostServers implements AutoCloseable {

    static final String KEY_MADE = "열쇠 파일 생김";
    static final String KEY_GONE = "열쇠 파일 없어짐";
    static final String PROFILE_MADE = "프로필 폴더 생김";
    static final String PROFILE_GONE = "프로필 폴더 없어짐";
    static final String NETWORK = "example-browser";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();

    private final Path profileRoot;
    private final Path profile;
    private final Path keyFile;
    private final HttpServer service;
    private final int proxyPort;
    private HttpServer proxy;
    private final List<String> events = new ArrayList<>();
    private final Map<String, Container> containers = new LinkedHashMap<>();
    /** 지운 컨테이너의 열쇠도 남긴다. 지운 뒤에 온 요청이 어느 컨테이너의 것인지 적는다. */
    private final Map<String, byte[]> keys = new LinkedHashMap<>();
    private final Set<String> refused = new HashSet<>();
    private final Map<String, Runnable> hooks = new HashMap<>();
    private final Map<String, Function<JsonNode, String>> answers = new HashMap<>();
    /** 동작마다 마지막 요청이 부른 주소다. */
    private final Map<String, String> called = new HashMap<>();
    private boolean keySeen;
    private boolean profileSeen;
    private int created;


    /** 컨테이너 하나의 상태다. 테스트가 바꾼다. */
    static final class Container {
        String profileKey;
        String image;
        /** 끝났으면 종료 코드다. */
        Integer exit;
        boolean running;
        boolean address = true;
        /** 프록시가 알리는 망 주소다. */
        String host = LOOPBACK.getHostAddress();
        boolean chromium = true;
        boolean lacking;
        String commit = "";
        /** 앞으로 이만큼의 준비 확인에는 서명 없이 답해 닿지 못한 것이 된다. */
        int mute;
        /** 서명해서 모른다고 답할 동작이다. 그 동작이 없는 옛 이미지를 흉내 낸다. */
        final Set<String> unknown = new HashSet<>();
        /** 앞으로 이만큼의 준비 확인에는 아직 Chromium 에 붙지 않았다고 답한다. */
        int detached;
    }


    public BrowserHostServers(Path profileRoot, String profileKey) {
        this.profileRoot = profileRoot;
        profile = profileRoot.resolve(profileKey);
        keyFile = keyFile(profileKey);
        try {
            service = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
            proxy = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        proxyPort = proxy.getAddress().getPort();
        service.createContext("/", exchange -> handle(exchange, this::serve));
        proxy.createContext("/", exchange -> handle(exchange, this::manage));
        service.start();
        proxy.start();
    }


    /** 그 프로필의 열쇠 파일이다. 기록에는 처음 받은 프로필의 것만 적는다. */
    final Path keyFile(String profileKey) {
        return profileRoot.resolve(profileKey).resolve(".fos-service").resolve("key");
    }


    /** 그 컨테이너가 켤 때 읽은 열쇠다. */
    synchronized byte[] key(String id) {
        return keys.get(id);
    }


    String proxyUrl() {
        return "http://" + LOOPBACK.getHostAddress() + ":" + proxyPort;
    }


    int servicePort() {
        return service.getAddress().getPort();
    }


    /** 지금까지의 기록이다. */
    public synchronized List<String> events() {
        observe();
        return List.copyOf(events);
    }


    /** 그 동작의 마지막 요청이 부른 {@code 주소:포트} 다. */
    synchronized String called(String operation) {
        return called.get(operation);
    }


    /** 준비 단계의 기록을 버린다. */
    public synchronized void forget() {
        observe();
        events.clear();
    }


    synchronized Container container(String id) {
        return containers.computeIfAbsent(id, ignored -> new Container());
    }


    synchronized Set<String> containerIds() {
        return Set.copyOf(containers.keySet());
    }


    /** 프록시가 그 컨테이너를 모르게 한다. */
    synchronized void lose(String id) {
        containers.remove(id);
    }


    /** 이 이름의 프록시 요청을 500 으로 거절한다. */
    synchronized void refuse(String event) {
        refused.add(event);
    }


    synchronized void accept(String event) {
        refused.remove(event);
    }


    /** 이 요청을 받으면 답하기 전에 이 일을 한다. */
    public synchronized void when(String event, Runnable work) {
        hooks.put(event, work);
    }


    /** 서비스의 그 동작이 요청 본문을 보고 정한 결과로 답하게 한다. 값이 봉인된 동작에는 본문을 주지 않는다. */
    public synchronized void answer(String operation, Function<JsonNode, String> result) {
        answers.put(operation, result);
    }


    /** 프록시가 연결을 받지 않게 한다. 그동안의 요청은 닿지 않아 기록에도 없다. */
    void proxyDown() {
        proxy.stop(0);
    }


    void proxyUp() throws IOException {
        proxy = HttpServer.create(new InetSocketAddress(LOOPBACK, proxyPort), 0);
        proxy.createContext("/", exchange -> handle(exchange, this::manage));
        proxy.start();
    }


    @Override
    public void close() {
        proxy.stop(0);
        service.stop(0);
    }


    private interface Handler {
        void accept(HttpExchange exchange, byte[] body) throws IOException;
    }


    private synchronized void handle(HttpExchange exchange, Handler handler) throws IOException {
        try (exchange) {
            handler.accept(exchange, exchange.getRequestBody().readAllBytes());
        }
    }


    private void record(String event) {
        observe();
        events.add(event);
        Runnable work = hooks.get(event);
        if (work != null) {
            work.run();
        }
    }


    private void observe() {
        boolean profileNow = Files.isDirectory(profile);
        boolean keyNow = Files.exists(keyFile);
        if (profileNow != profileSeen) {
            events.add(profileNow ? PROFILE_MADE : PROFILE_GONE);
        }
        if (keyNow != keySeen) {
            events.add(keyNow ? KEY_MADE : KEY_GONE);
        }
        profileSeen = profileNow;
        keySeen = keyNow;
    }


    private void manage(HttpExchange exchange, byte[] body) throws IOException {
        String[] path = exchange.getRequestURI().getPath().split("/");
        String id = path[2];
        String action = switch (exchange.getRequestMethod() + " " + path[path.length - 1]) {
            case "GET json" -> path.length == 3 ? "list" : "inspect";
            case "POST create" -> "create";
            case "POST start" -> "start";
            case "POST stop" -> "stop";
            default -> "DELETE".equals(exchange.getRequestMethod()) ? "remove" : "unknown";
        };
        String event = "list".equals(action) || "create".equals(action) ? action : action + " " + id;
        record(event);
        if (refused.contains(event)) {
            respond(exchange, 500, "{}");
        } else if ("list".equals(action)) {
            respond(exchange, 200, JSON.writeValueAsString(containers.entrySet().stream().map(row -> Map.of("Id", row.getKey(),
                "State", row.getValue().running ? "running" : "exited", "Labels", Map.of("fos-browser-user", row.getValue().profileKey))).toList()));
        } else if ("create".equals(action)) {
            JsonNode asked = JSON.readTree(body);
            Container made = container("c" + ++created);
            made.profileKey = asked.path("Labels").path("fos-browser-user").asString("");
            made.image = asked.path("Image").asString("");
            respond(exchange, 201, "{\"Id\":\"c" + created + "\"}");
        } else if (containers.containsKey(id)) {
            respond(exchange, 200, change(action, id, containers.get(id)));
        } else {
            respond(exchange, 404, "{}");
        }
    }


    private String change(String action, String id, Container container) throws IOException {
        switch (action) {
            case "start" -> {
                container.running = container.exit == null;
                Path handed = keyFile(container.profileKey);
                if (Files.exists(handed)) {
                    keys.put(id, Base64.getDecoder().decode(Files.readString(handed).strip()));
                }
            }
            case "stop" -> container.running = false;
            case "remove" -> containers.remove(id);
            default -> {
                boolean reachable = container.running && container.address;
                return JSON.writeValueAsString(Map.of("State", Map.of("Status", container.running ? "running" : "exited",
                    "ExitCode", container.exit == null ? 0 : container.exit), "Config", Map.of("Image", container.image),
                    "NetworkSettings", Map.of("Networks", Map.of(NETWORK, Map.of("IPAddress", reachable ? container.host : "")))));
            }
        }
        return "{}";
    }


    private void serve(HttpExchange exchange, byte[] body) throws IOException {
        String operation = exchange.getRequestURI().getPath().substring("/v1/".length());
        String id = keys.entrySet().stream().filter(row -> signed(exchange, body, row.getValue())).map(Map.Entry::getKey).findFirst().orElse("?");
        called.put(operation, header(exchange, "Host"));
        record(id + " " + operation);
        Container container = containers.get(id);
        if (container == null || !container.running || "ready".equals(operation) && container.mute-- > 0) {
            respond(exchange, 503, "{\"ok\":false,\"code\":\"no_key\"}");
            return;
        }
        boolean sealed = Arrays.stream(ServiceOperation.values()).filter(each -> each.operationName().equals(operation)).findFirst().orElseThrow().sealedBody();
        JsonNode asked = sealed || body.length == 0 ? JSON.createObjectNode() : JSON.readTree(body);
        JsonNode result = JSON.readTree("ready".equals(operation) ? ready(container) : answers.getOrDefault(operation, ignored -> "{}").apply(asked));
        if (sealed) {
            LoginCipher cipher = new LoginCipher(keys.get(id), "POST", exchange.getRequestURI().getPath(), header(exchange, ServiceSignature.CALLER),
                header(exchange, ServiceSignature.TIME), header(exchange, ServiceSignature.DEADLINE), header(exchange, ServiceSignature.NONCE));
            result = ReflectionTestUtils.invokeMethod(cipher, "seal", JSON.writeValueAsBytes(result), new byte[12], "response");
        }
        ObjectNode reply = container.unknown.contains(operation) ? JSON.createObjectNode().put("ok", false).put("code", "unknown_operation")
            : JSON.createObjectNode().put("ok", true).set("result", result);
        byte[] bytes = JSON.writeValueAsBytes(reply);
        exchange.getResponseHeaders().add(ServiceSignature.SIGNATURE,
            ServiceSignature.response(ServiceKeys.authKey(keys.get(id)), header(exchange, ServiceSignature.NONCE), 200, bytes));
        respond(exchange, 200, new String(bytes, StandardCharsets.UTF_8));
    }


    private static String ready(Container container) {
        List<String> operations = container.lacking ? List.of("ready")
            : Arrays.stream(ServiceOperation.values()).map(ServiceOperation::operationName).toList();
        return JSON.writeValueAsString(Map.of("operations", operations, "chromium", container.chromium,
            "attached", container.chromium && container.detached-- <= 0, "commit", container.commit));
    }


    private static boolean signed(HttpExchange exchange, byte[] body, byte[] key) {
        String expected = ServiceSignature.request(ServiceKeys.authKey(key), exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
            header(exchange, ServiceSignature.CALLER), header(exchange, ServiceSignature.TIME), header(exchange, ServiceSignature.DEADLINE),
            header(exchange, ServiceSignature.NONCE), body);
        return ServiceSignature.matches(expected, header(exchange, ServiceSignature.SIGNATURE));
    }


    private static String header(HttpExchange exchange, String name) {
        return exchange.getRequestHeaders().getFirst(name);
    }


    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
