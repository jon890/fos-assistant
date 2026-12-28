package com.bifos.assistant.connector.secret.infra;

import com.bifos.assistant.connector.connection.application.port.ConnectorRelayProbe;
import com.bifos.assistant.connector.connection.domain.RelayTools;
import com.bifos.assistant.connector.connection.domain.ConnectorToolPolicies;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorRemote;
import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 중계하는 원격 플러그인의 원격 서버에 값과 함께 붙어 마지막 목록을 받는다(docs/features/platform/user-secret-store/design.md 의 「PR3 원격
 * 중계」 의 마지막 목록). 등록과 연결 확인이 부른다. 로그에는 플러그인 id 와 까닭 낱말만 남긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RemoteMcpProbe implements ConnectorRelayProbe {
    /** 마지막 목록을 받을 때 알리는 protocol 버전이다. 서버가 다른 버전으로 답하면 그 버전을 쓴다. */
    public static final String PROTOCOL_VERSION = "2025-06-18";
    private static final Duration SNAPSHOT_TIMEOUT = Duration.ofSeconds(30);
    /** 목록을 이어 받는 쪽 수의 상한이다. */
    public static final int TOOL_PAGES = 5;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RemoteMcpTransport transport;


    /**
     * 중계하는 원격 플러그인의 원격 서버에 값(없으면 헤더 없이)으로 붙어 {@code initialize} 결과와 {@code tools/list} 결과를 받는다. {@code nextCursor} 는
     * {@value #TOOL_PAGES} 쪽까지 이어 받는다. 원격 session 이 있으면 끝에 닫는다.
     *
     * @return 목록을 받지 못했거나, 받은 목록에 선언한 도구가 하나도 없으면 빈 값
     */
    @Override
    public Optional<String> snapshot(ConnectorManifest manifest, Map<String, String> values, String accessToken) {
        String connectorId = manifest.id();
        ConnectorRemote remote = manifest.remoteServer();
        Optional<Map<String, String>> credentials = remote == null ? Optional.empty()
            : RemoteMcpTransport.credentialHeaders(remote, values)
                .map(headers -> accessToken == null ? headers : RemoteMcpTransport.withBearer(headers, accessToken));
        if (credentials.isEmpty()) {
            log.warn("connector {} relay snapshot failed: missing_values", connectorId);
            return Optional.empty();
        }
        String session = null;
        try {
            ObjectNode initialize = request("fos-relay-initialize", "initialize");
            initialize.putObject("params").put("protocolVersion", PROTOCOL_VERSION).putObject("capabilities");
            ((ObjectNode)initialize.get("params")).putObject("clientInfo").put("name", "fos-connector-relay").put("version", "1");
            JsonNode initialized;
            try (RemoteMcpReply reply = post(remote, credentials.get(), null, null, initialize)) {
                initialized = result(reply, "fos-relay-initialize");
                session = reply.sessionId();
            }
            String version = initialized.path("protocolVersion").isString() ? initialized.get("protocolVersion").asString() : PROTOCOL_VERSION;
            ObjectNode notice = JSON.createObjectNode().put("jsonrpc", "2.0").put("method", "notifications/initialized");
            try (RemoteMcpReply reply = post(remote, credentials.get(), session, version, notice)) {
                reply.body().readNBytes(RemoteMcpTransport.MESSAGE_MAX_BYTES);
            }
            JsonNode tools = tools(remote, credentials.get(), session, version);
            String identityTool = manifest.tools().stream().map(tool -> tool.callConstraints())
                .filter(constraints -> constraints != null && constraints.valid() && constraints.profileFile() != null)
                .map(constraints -> constraints.profileFile().identityTool()).findFirst().orElse(null);
            boolean identityToolListed = identityTool != null && RelayTools.callable(manifest, tools, identityTool);
            String accountLogin = accountLogin(manifest, remote, credentials.get(), session, version, identityToolListed);
            if (accountLogin != null) {
                ((ObjectNode)tools).put("account_login", accountLogin);
            }
            List<String> missing = RelayTools.missing(manifest, tools);
            if (!missing.isEmpty()) {
                log.warn("connector {} relay snapshot lacks {} declared tools: {}", connectorId, missing.size(), missing);
            }
            if (RelayTools.lacksEveryDeclared(manifest, tools)) {
                throw new RemoteMcpFailure("no_declared_tools");
            }
            return Optional.of(RelayTools.stored(manifest, initialized, tools).orElseThrow(() -> new RemoteMcpFailure("too_large")));
        } catch (RemoteMcpFailure ex) {
            log.warn("connector {} relay snapshot failed: {}", connectorId, ex.getMessage());
            return Optional.empty();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (IOException | RuntimeException ex) {
            log.warn("connector {} relay snapshot failed: {}", connectorId, ex instanceof HttpTimeoutException ? "timeout" : "transport");
            return Optional.empty();
        } finally {
            close(remote, credentials.get(), session);
        }
    }


    /** 프로필 파일 제한이 선언됐으면 연결 때 확인한 계정 이름을 목록 스냅샷에 보관한다. */
    private String accountLogin(ConnectorManifest manifest, ConnectorRemote remote, Map<String, String> credentials, String session,
        String version, boolean identityToolListed) {
        for (var tool : manifest.tools()) {
            var constraints = tool.callConstraints();
            var profile = constraints == null ? null : constraints.profileFile();
            if (profile == null || !constraints.valid()) {
                continue;
            }
            String identityTool = profile.identityTool();
            String resultPath = profile.identityResultPath();
            if (identityTool.isBlank() || resultPath.isBlank() || !identityToolListed
                || ConnectorToolPolicies.find(manifest, identityTool).filter(policy -> policy.risk() == ToolRisk.READ).isEmpty()) {
                return null;
            }
            ObjectNode call = request("fos-relay-account", "tools/call");
            call.putObject("params").put("name", identityTool).putObject("arguments");
            JsonNode result;
            try (RemoteMcpReply reply = post(remote, credentials, session, version, call)) {
                result = result(reply, "fos-relay-account");
            } catch (IOException | InterruptedException | RemoteMcpFailure ex) {
                if (ex instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                return null;
            }
            JsonNode identity = result.path("structuredContent");
            for (String component : resultPath.split("\\.")) {
                identity = identity.path(component);
            }
            if (identity.isString() && !identity.asString().isBlank()) {
                return identity.asString();
            }
            for (JsonNode content : result.path("content")) {
                if (content.path("type").asString("").equals("text") && content.path("text").isString()) {
                    try {
                        JsonNode decoded = JSON.readTree(content.path("text").asString());
                        for (String component : resultPath.split("\\.")) {
                            decoded = decoded.path(component);
                        }
                        if (decoded.isString() && !decoded.asString().isBlank()) {
                            return decoded.asString();
                        }
                    } catch (RuntimeException ignored) {
                        return null;
                    }
                }
            }
            return null;
        }
        return null;
    }


    private JsonNode tools(ConnectorRemote remote, Map<String, String> credentials, String session, String version)
        throws IOException, InterruptedException, RemoteMcpFailure {
        ObjectNode merged = null;
        String cursor = null;
        for (int page = 0; page < TOOL_PAGES; page++) {
            String id = "fos-relay-tools-" + page;
            ObjectNode list = request(id, "tools/list");
            if (cursor != null) {
                list.putObject("params").put("cursor", cursor);
            }
            JsonNode result;
            try (RemoteMcpReply reply = post(remote, credentials, session, version, list)) {
                result = result(reply, id);
            }
            if (!result.path("tools").isArray()) {
                throw new RemoteMcpFailure("malformed");
            }
            if (merged == null) {
                merged = (ObjectNode)result.deepCopy();
            } else {
                ((ArrayNode)merged.get("tools")).addAll((ArrayNode)result.get("tools"));
            }
            merged.remove("nextCursor");
            cursor = result.path("nextCursor").isString() ? result.get("nextCursor").asString() : null;
            if (cursor == null) {
                return merged;
            }
        }
        throw new RemoteMcpFailure("too_many_pages");
    }


    private RemoteMcpReply post(ConnectorRemote remote, Map<String, String> credentials, String session, String version, JsonNode body)
        throws IOException, InterruptedException, RemoteMcpFailure {
        Map<String, String> headers = new LinkedHashMap<>(credentials);
        headers.put("Content-Type", "application/json");
        headers.put("Accept", RemoteMcpTransport.ACCEPT);
        if (session != null) {
            headers.put(RemoteMcpTransport.SESSION_HEADER, session);
        }
        if (version != null) {
            headers.put(RemoteMcpTransport.PROTOCOL_HEADER, version);
        }
        RemoteMcpReply reply = transport.send("POST", remote.url(), headers, JSON.writeValueAsBytes(body), SNAPSHOT_TIMEOUT);
        if (reply.status() / 100 != 2) {
            reply.close();
            throw new RemoteMcpFailure("status_" + reply.status());
        }
        return reply;
    }


    /** 답의 {@code result} 다. 오류 응답이면 실패다. */
    private static JsonNode result(RemoteMcpReply reply, String id) throws RemoteMcpFailure {
        JsonNode message = RemoteMcpTransport.message(reply, id);
        if (!message.path("result").isObject()) {
            throw new RemoteMcpFailure("rpc_error");
        }
        return message.get("result");
    }


    /** 원격 session 을 닫는다. 실패해도 결과에 영향을 주지 않는다. */
    private void close(ConnectorRemote remote, Map<String, String> credentials, String session) {
        if (session == null) {
            return;
        }
        Map<String, String> headers = new LinkedHashMap<>(credentials);
        headers.put(RemoteMcpTransport.SESSION_HEADER, session);
        try (RemoteMcpReply reply = transport.send("DELETE", remote.url(), headers, null, SNAPSHOT_TIMEOUT)) {
            reply.body().readNBytes(RemoteMcpTransport.MESSAGE_MAX_BYTES);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException ex) {
            // 원격 서버가 session 을 스스로 만료한다.
        }
    }


    private static ObjectNode request(String id, String method) {
        return JSON.createObjectNode().put("jsonrpc", "2.0").put("id", id).put("method", method);
    }
}
