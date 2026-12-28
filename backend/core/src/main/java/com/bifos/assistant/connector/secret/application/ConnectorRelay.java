package com.bifos.assistant.connector.secret.application;

import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.application.dto.ConnectionAccessToken;
import com.bifos.assistant.connector.connection.application.port.ConnectionOAuth;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.RelayCallArguments;
import com.bifos.assistant.connector.connection.domain.ConnectorToolPolicies;
import com.bifos.assistant.connector.connection.domain.ToolPolicy;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.secret.application.support.RelayWriteDeadline;
import com.bifos.assistant.connector.connection.infra.ConnectorRelayTokens;
import com.bifos.assistant.connector.secret.application.dto.CredentialRedeemed;
import com.bifos.assistant.connector.secret.application.dto.RelayAnswer;
import com.bifos.assistant.connector.secret.application.dto.RelayRequest;
import com.bifos.assistant.connector.connection.domain.RelayTools;
import com.bifos.assistant.connector.secret.infra.RemoteMcpFailure;
import com.bifos.assistant.connector.secret.infra.RemoteMcpProbe;
import com.bifos.assistant.connector.secret.infra.RemoteMcpReply;
import com.bifos.assistant.connector.secret.infra.RemoteMcpTransport;
import com.bifos.assistant.hermes.domain.ConnectorCallError;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorRemote;
import java.io.IOException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 원격 플러그인 바인딩의 Control Plane 중계다(docs/features/platform/user-secret-store/design.md 의 「PR3 원격 중계」, 스펙 DECISION16).
 *
 * <p>Hermes 의 Streamable HTTP 요청을 원격 서버로 넘긴다. 도구 호출에만 값 표식을 값 받기와 같이 확인하고 헤더 틀에 값을 넣는다. 목록 요청은 값
 * 없이 보내고, 원격 서버가 401 이나 403 으로 거절하면 마지막 목록({@code relay_tools})으로 답한다. 그때 원격 session 이 없으므로 중계가 만든
 * {@value #RELAY_SESSION} session 을 주고, 그 session 의 도구 호출은 원격 session 을 따로 열어 보낸다. 값, 표식, 주소, 본문은 로그에 남기지
 * 않는다.
 *
 * <p>도구 목록은 {@link RelayTools} 로 걸러 주고, 도구 호출도 저장한 마지막 목록을 같은 규칙으로 걸러 남는 도구만 보낸다.
 *
 * <p>단추로 연결한 플러그인의 도구 호출에는 그 연결의 access token 을 {@code Authorization: Bearer} 로 넣는다. 401 이면 토큰을 한 번 새로 받고,
 * 읽기로 선언한 도구만 한 번 다시 보낸다(docs/features/connectors/google-drive/design.md 의 「토큰 넣기와 갱신」).
 */
@Slf4j
@Component
public class ConnectorRelay {
    static final String RELAY_SESSION = "fos-relay-";
    static final String CREDENTIAL_ARG = "_fos_credential";
    /** 쓰기가 실행됐는지 모를 때의 안내다. 두 번 쓰지 않게, 바뀌지 않은 것을 확인해도 사용자에게 먼저 묻게 한다. */
    private static final String CHECK_FIRST = "스스로 다시 부르지 않는다. 결과가 바뀌었는지 먼저 읽어 보고 사용자에게 알린다."
        + " 바뀌지 않았으면 다시 할지 묻고, 읽지 못하면 실행됐는지 모른다고 알린다";
    private static final Duration CALL_TIMEOUT = Duration.ofMinutes(5);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ConnectorRelayTokens tokens;
    private final ConnectorBindingRepository bindings;
    private final ConnectorCatalogCache catalog;
    private final ConnectorCredentials credentials;
    private final ConnectionOAuth oauth;
    private final RemoteMcpTransport transport;
    private final TransactionTemplate transactions;
    private final RelayConnectSignals signals;
    private final RelayToolRecorder recorder;
    private final RelayWriteDeadline writes;


    public ConnectorRelay(ConnectorRelayTokens tokens, ConnectorBindingRepository bindings, ConnectorCatalogCache catalog,
        ConnectorCredentials credentials, ConnectionOAuth oauth, RemoteMcpTransport transport, PlatformTransactionManager transactionManager,
        RelayConnectSignals signals, RelayToolRecorder recorder, RelayWriteDeadline writes) {
        this.tokens = tokens;
        this.bindings = bindings;
        this.catalog = catalog;
        this.credentials = credentials;
        this.oauth = oauth;
        this.transport = transport;
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setReadOnly(true);
        this.signals = signals;
        this.recorder = recorder;
        this.writes = writes;
    }


    /**
     * 중계 바인딩이 가리키는 것이다.
     *
     * @param stored 저장한 {@code relay_tools} 의 글. 새 목록을 쓸 때 그대로인지 대조한다
     * @param cached {@code stored} 를 읽은 것. 없거나 읽지 못하면 null
     */
    private record Target(long bindingId, long ownerId, long connectionId, String connectorId, String profile, ConnectorManifest manifest, String stored,
        JsonNode cached) {
        ConnectorRemote remote() {
            return manifest.remoteServer();
        }
    }


    /**
     * 요청 하나를 처리한다. 표식이 틀렸거나 바인딩이 없거나 해제됐거나 중계 대상이 아니면 404 다.
     *
     * @throws InterruptedException 원격 요청을 기다리다 끊겼다
     */
    public RelayAnswer handle(RelayRequest request) throws InterruptedException {
        Optional<Target> found = tokens.verify(request.token()).flatMap(this::target);
        if (found.isEmpty()) {
            return RelayAnswer.status(404);
        }
        Target target = found.get();
        boolean relaySession = request.sessionId() != null && request.sessionId().startsWith(RELAY_SESSION);
        try {
            return switch (request.method()) {
                case "GET" -> relaySession ? RelayAnswer.status(405) : forward(target, request, "GET", Map.of(), null, null);
                case "DELETE" -> relaySession ? RelayAnswer.status(200) : forward(target, request, "DELETE", Map.of(), null, null);
                case "POST" -> post(target, request, relaySession);
                default -> RelayAnswer.status(405);
            };
        } catch (IOException | IllegalArgumentException ex) {
            // 원격 주소를 읽지 못한 예외의 메시지에는 주소가 들어 있어 응답과 로그에 넣지 않는다.
            log.warn("connector-relay failed binding={} reason=transport", target.bindingId());
            return RelayAnswer.status(502);
        }
    }


    private RelayAnswer post(Target target, RelayRequest request, boolean relaySession) throws IOException, InterruptedException {
        JsonNode message;
        try {
            message = request.body() == null ? null : JSON.readTree(request.body());
        } catch (RuntimeException ex) {
            message = null;
        }
        // Hermes 의 MCP 클라이언트는 묶음을 보내지 않는다. 묶음 안의 도구 호출을 따로 확인하지 않으려고 받지 않는다.
        if (message == null || !message.isObject()) {
            return RelayAnswer.status(400);
        }
        String word = message.path("method").asString("");
        RpcMethod method = RpcMethod.of(word);
        JsonNode id = message.get("id");
        if (method == RpcMethod.CALL_TOOL) {
            // id 없는 도구 호출은 답을 받을 수 없다. 확인을 거치지 않고 원격 서버에 닿지 않게 받지 않는다.
            return id == null ? RelayAnswer.status(400) : call(target, request, (ObjectNode)message, relaySession);
        }
        if (relaySession) {
            if (method == RpcMethod.LIST_TOOLS && id != null && target.cached() != null) {
                signalListed(target);
            }
            return cachedAnswer(target, method, id).orElseGet(() -> id == null ? RelayAnswer.status(202)
                : json(error(id, -32601, "Method not found"), request.sessionId()));
        }
        RelayAnswer answer = forward(target, request, "POST", Map.of(), JSON.writeValueAsBytes(message), word);
        if ((answer.status() == 401 || answer.status() == 403) && method.cached() && id != null && target.cached() != null) {
            closeQuietly(answer);
            String session = method == RpcMethod.INITIALIZE ? RELAY_SESSION + random() : request.sessionId();
            if (method == RpcMethod.INITIALIZE) {
                signals.opened(target.bindingId());
            } else if (method == RpcMethod.LIST_TOOLS) {
                signalListed(target);
            }
            return cachedAnswer(target, method, id).map(found -> new RelayAnswer(200, found.contentType(), session, found.body(), null))
                .orElseThrow();
        }
        if (method == RpcMethod.LIST_TOOLS && id != null && answer.status() / 100 == 2 && answer.stream() != null) {
            return listed(target, request, (ObjectNode)message, answer);
        }
        if (method == RpcMethod.INITIALIZE && id != null && answer.status() / 100 == 2) {
            signals.opened(target.bindingId());
        }
        return answer;
    }


    /** 중계가 가르는 MCP 메서드다. 모르는 메서드는 {@code OTHER} 이고 받은 글 그대로 원격 서버로 넘긴다. */
    private enum RpcMethod {
        INITIALIZE("initialize"),
        LIST_TOOLS("tools/list"),
        CALL_TOOL("tools/call"),
        PING("ping"),
        OTHER("");


        private final String wire;


        RpcMethod(String wire) {
            this.wire = wire;
        }


        static RpcMethod of(String word) {
            for (RpcMethod method : values()) {
                if (method.wire.equals(word)) {
                    return method;
                }
            }
            return OTHER;
        }


        /** 원격 서버가 값 없는 요청을 거절할 때 마지막 목록으로 답하는 메서드인가. */
        boolean cached() {
            return this == INITIALIZE || this == LIST_TOOLS || this == PING;
        }
    }


    /** gateway 가 도구 목록까지 받았다고 알린다. 알리지 못해도 답은 보낸다. 그때는 반영 예정 시각까지 기다린다. */
    private void signalListed(Target target) {
        try {
            signals.listed(target.bindingId());
        } catch (RuntimeException ex) {
            log.warn("connector-relay signal failed binding={} reason={}", target.bindingId(), ex.getClass().getSimpleName());
        }
    }


    /**
     * 원격 서버의 {@code tools/list} 답에서 그 id 의 응답을 읽어 마지막 목록을 새로 쓰고, 열린 도구만 JSON 으로 답한다. 목록을 거르는 플러그인이면
     * 남은 쪽도 이어 받아 한 번에 답한다. 한 쪽만 저장하면 다른 쪽의 도구를 부를 수 없기 때문이다.
     */
    private RelayAnswer listed(Target target, RelayRequest request, ObjectNode message, RelayAnswer answer)
        throws IOException, InterruptedException {
        try {
            JsonNode response = response(answer, message.get("id"));
            if (response.path("result") instanceof ObjectNode result) {
                if (RelayTools.filtered(target.manifest()) && !message.path("params").has("cursor")) {
                    appendPages(target, request, message, result);
                    if (target.cached() != null && result.path("tools").isArray()) {
                        recorder.record(target.ownerId(), target.connectionId(), target.manifest(), target.stored(), result);
                    }
                }
                show(target, result);
                signalListed(target);
            }
            return json(response, answer.sessionId());
        } catch (RemoteMcpFailure ex) {
            log.warn("connector-relay failed binding={} reason={}", target.bindingId(), ex.getMessage());
            return RelayAnswer.status(502);
        }
    }


    private static JsonNode response(RelayAnswer answer, JsonNode id) throws IOException, RemoteMcpFailure {
        try (RemoteMcpReply reply = new RemoteMcpReply(answer.status(), answer.contentType(), answer.sessionId(), answer.stream())) {
            return RemoteMcpTransport.message(reply, id.asString());
        }
    }


    /** 다음 쪽이 있으면 {@value RemoteMcpProbe#TOOL_PAGES} 쪽까지 이어 받아 첫 쪽에 붙인다. */
    private void appendPages(Target target, RelayRequest request, ObjectNode message, ObjectNode result)
        throws IOException, InterruptedException, RemoteMcpFailure {
        JsonNode cursor = result.remove("nextCursor");
        for (int page = 1; cursor != null && cursor.isString(); page++) {
            if (page == RemoteMcpProbe.TOOL_PAGES) {
                throw new RemoteMcpFailure("too_many_pages");
            }
            ObjectNode next = message.deepCopy();
            ObjectNode params = next.path("params") instanceof ObjectNode given ? given : next.putObject("params");
            params.set("cursor", cursor);
            RelayAnswer answer = forward(target, request, "POST", Map.of(), JSON.writeValueAsBytes(next), RpcMethod.LIST_TOOLS.wire);
            if (answer.status() / 100 != 2 || answer.stream() == null) {
                closeQuietly(answer);
                throw new RemoteMcpFailure("status_" + answer.status());
            }
            JsonNode more = response(answer, message.get("id")).path("result");
            if (!(result.path("tools") instanceof ArrayNode tools) || !(more.path("tools") instanceof ArrayNode added)) {
                throw new RemoteMcpFailure("malformed");
            }
            tools.addAll(added);
            cursor = more.get("nextCursor");
        }
    }


    /** 비서에게 줄 목록으로 고친다. 원격 서버의 답과 저장한 목록이 함께 쓴다. */
    private static void show(Target target, ObjectNode result) {
        for (String tool : RelayTools.lostReadMarks(target.manifest(), result)) {
            log.warn("connector-relay hides connector={} tool={} reason=not_read_only", target.connectorId(), tool);
        }
        RelayTools.show(target.manifest(), result);
        openSchemas(result);
    }


    /** 마지막 목록으로 답한다. 답할 수 없는 메서드면 빈 값이다. */
    private Optional<RelayAnswer> cachedAnswer(Target target, RpcMethod method, JsonNode id) {
        if (target.cached() == null || id == null) {
            return Optional.empty();
        }
        ObjectNode result = switch (method) {
            case INITIALIZE -> {
                ObjectNode initialize = (ObjectNode)target.cached().path("initialize").deepCopy();
                // 중계는 도구만 넘긴다. 다른 기능을 알리면 Hermes 가 그 목록을 물어 -32601 을 받는다.
                JsonNode tools = initialize.path("capabilities").get("tools");
                ObjectNode capabilities = initialize.putObject("capabilities");
                capabilities.set("tools", tools == null ? JSON.createObjectNode() : tools);
                yield initialize;
            }
            case LIST_TOOLS -> {
                ObjectNode listed = (ObjectNode)target.cached().path("tools").deepCopy();
                show(target, listed);
                yield listed;
            }
            case PING -> JSON.createObjectNode();
            case CALL_TOOL, OTHER -> null;
        };
        if (result == null) {
            return Optional.empty();
        }
        ObjectNode response = base(id);
        response.set("result", result);
        return Optional.of(json(response, null));
    }


    /**
     * 도구 호출이다. 저장한 목록에서 열린 도구가 아니면 값을 꺼내지 않고 오류 결과를 답한다. 열린 도구면 인자의 값 표식을 떼고 값 받기와 같이
     * 확인한다. 통과하면 헤더 틀에 값을 넣어 보내고, 아니면 원격 서버에 보내지 않고 오류 결과를 답한다. 원격 서버가 값을 거절하면 상태를 넘기지
     * 않고 오류 결과로 답한다.
     */
    private RelayAnswer call(Target target, RelayRequest request, ObjectNode message, boolean relaySession)
        throws IOException, InterruptedException {
        JsonNode id = message.get("id");
        JsonNode cached = target.cached() == null ? JSON.createObjectNode() : target.cached().path("tools");
        String toolName = message.path("params").path("name").asString("");
        if (!RelayTools.callable(target.manifest(), cached, toolName)) {
            return refused(target, id, "tool_not_open", request.sessionId());
        }
        JsonNode arguments = message.path("params").get("arguments");
        boolean argumentObject = arguments instanceof ObjectNode;
        Map<String, String> stringArguments = new LinkedHashMap<>();
        Set<String> presentArguments = new HashSet<>();
        Set<String> trueBooleanArguments = new HashSet<>();
        if (argumentObject) {
            for (var entry : arguments.properties()) {
                if (!CREDENTIAL_ARG.equals(entry.getKey())) {
                    presentArguments.add(entry.getKey());
                }
                if (entry.getValue().isString()) {
                    stringArguments.put(entry.getKey(), entry.getValue().asString());
                } else if (entry.getValue().isBoolean() && entry.getValue().asBoolean()) {
                    trueBooleanArguments.add(entry.getKey());
                }
            }
        }
        RelayCallArguments checkedArguments = new RelayCallArguments(argumentObject, stringArguments, presentArguments, trueBooleanArguments);
        String accountLogin = target.cached() == null ? null : target.cached().path("account_login").asString(null);
        if (!RelayTools.argumentsAllowed(target.manifest(), toolName, checkedArguments, accountLogin)) {
            boolean unknownAccount = RelayTools.needsAccount(target.manifest(), toolName) && (accountLogin == null || accountLogin.isBlank());
            return refused(target, id, unknownAccount ? "account_unknown" : "arguments_not_allowed", request.sessionId());
        }
        JsonNode ticket = arguments instanceof ObjectNode args ? args.remove(CREDENTIAL_ARG) : null;
        if (ticket == null || !ticket.isString()) {
            return refused(target, id, "ticket", request.sessionId());
        }
        CredentialRedeemed redeemed = credentials.redeem(ticket.asString(), ConnectorConnection.vaultOf(target.connectionId()),
            target.connectorId(), target.profile(), target.manifest().holdsValues());
        if (redeemed.rejection() != null) {
            return refused(target, id, redeemed.rejection().word(), request.sessionId());
        }
        Optional<Map<String, String>> headers = RemoteMcpTransport.credentialHeaders(target.remote(), redeemed.values());
        if (headers.isEmpty()) {
            return refused(target, id, "reconnect_required", request.sessionId());
        }
        byte[] body = JSON.writeValueAsBytes(message);
        Optional<ToolRisk> risk = ConnectorToolPolicies.find(target.manifest(), message.path("params").path("name").asString(""))
            .map(ToolPolicy::risk);
        boolean read = risk.filter(declared -> declared == ToolRisk.READ).isPresent();
        CallAttempt attempt = () -> {
            if (target.manifest().remoteOAuth()) {
                return callWithToken(target, request, headers.get(), body, id, relaySession, read);
            }
            RelayAnswer answer = sendCall(target, request, headers.get(), body, id, relaySession);
            if (answer.status() == 401 || answer.status() == 403) {
                closeQuietly(answer);
                // 넣은 값이 없으면 다시 연결해도 달라지지 않는다.
                return refused(target, id, target.manifest().holdsValues() ? "credential_rejected" : "service_refused", request.sessionId());
            }
            return answer;
        };
        if (read || risk.isEmpty()) {
            return attempt.send();
        }
        // 쓰기는 답을 흘려보내지 않고 다 받은 뒤 넘긴다. 답이 끊겼거나 늦거나 읽을 수 없거나 5xx 면 실행됐는지 알 수 없다. 다시 보내지 않고 모른다고
        // 답한다. 상태만 넘기면 비서가 실패로 읽고 같은 쓰기를 되풀이할 수 있다.
        return writes.send(() -> {
            RelayAnswer answer = attempt.send();
            try {
                if (answer.status() / 100 == 5) {
                    closeQuietly(answer);
                }
                return answer.status() / 100 != 2 || answer.stream() == null ? answer : json(response(answer, id), answer.sessionId());
            } catch (RemoteMcpFailure ex) {
                throw new IOException(ex.getMessage(), ex);
            }
        }).filter(answer -> answer.status() / 100 != 5).orElseGet(() -> refused(target, id, "unanswered", request.sessionId()));
    }


    /** 도구 호출을 원격 서버에 한 번 보내는 일이다. */
    private interface CallAttempt {
        RelayAnswer send() throws IOException, InterruptedException;
    }


    private RelayAnswer sendCall(Target target, RelayRequest request, Map<String, String> headers, byte[] body, JsonNode id,
        boolean relaySession) throws IOException, InterruptedException {
        return relaySession
            ? separateSession(target, request, headers, body, id)
            : forward(target, request, "POST", headers, body, RpcMethod.CALL_TOOL.wire);
    }


    /**
     * access token 을 넣은 도구 호출이다. HTTP 상태를 본문보다 먼저 본다. 401 이면 토큰을 한 번 새로 받는다. 읽기 도구만 새 토큰으로 한 번 다시
     * 보내고, 그 밖의 도구는 첫 호출이 실행됐는지 알 수 없어 다시 보내지 않는다. 403 은 권한 부족, 꺼진 API, 한도 초과가 모두 될 수 있어 토큰을
     * 새로 받지 않고 연결 상태도 바꾸지 않는다.
     */
    private RelayAnswer callWithToken(Target target, RelayRequest request, Map<String, String> headers, byte[] body, JsonNode id,
        boolean relaySession, boolean read) throws IOException, InterruptedException {
        ConnectionAccessToken token = oauth.accessToken(target.connectionId(), null);
        if (token.failure() != null) {
            return tokenRefused(target, id, token.failure(), request.sessionId());
        }
        RelayAnswer answer = sendCall(target, request, RemoteMcpTransport.withBearer(headers, token.value()), body, id, relaySession);
        if (answer.status() == 401) {
            closeQuietly(answer);
            ConnectionAccessToken renewed = oauth.accessToken(target.connectionId(), token.value());
            if (!read) {
                // 첫 호출이 실행됐을 수 있다. 토큰을 받지 못했어도 그대로 다시 부르라고 답하지 않는다.
                return refused(target, id, renewed.failure() == null ? "unconfirmed"
                    : "unconfirmed_" + tokenReason(renewed.failure()), request.sessionId());
            }
            if (renewed.failure() != null) {
                return tokenRefused(target, id, renewed.failure(), request.sessionId());
            }
            answer = sendCall(target, request, RemoteMcpTransport.withBearer(headers, renewed.value()), body, id, relaySession);
        }
        if (answer.status() == 401 || answer.status() == 403) {
            closeQuietly(answer);
            return refused(target, id, answer.status() == 401 ? "credential_rejected" : "forbidden", request.sessionId());
        }
        return answer;
    }


    private RelayAnswer tokenRefused(Target target, JsonNode id, ConnectorCallError failure, String session) {
        return refused(target, id, tokenReason(failure), session);
    }


    private static String tokenReason(ConnectorCallError failure) {
        return failure == ConnectorCallError.CREDENTIAL_REJECTED ? "reconnect_required" : "unavailable";
    }


    /**
     * 중계가 대신 연 session 의 도구 호출이다. 원격 서버에는 session 이 없어, 값을 넣은 {@code initialize} 와 {@code notifications/initialized}
     * 로 원격 session 을 따로 열고 호출한 뒤 닫는다. 답은 JSON 으로 돌려준다.
     */
    private RelayAnswer separateSession(Target target, RelayRequest request, Map<String, String> credentials, byte[] call, JsonNode id)
        throws IOException, InterruptedException {
        String version = request.protocolVersion() != null ? request.protocolVersion() : target.cached() == null
            ? RemoteMcpProbe.PROTOCOL_VERSION : target.cached().path("initialize").path("protocolVersion").asString(RemoteMcpProbe.PROTOCOL_VERSION);
        ObjectNode initialize = base(JSON.getNodeFactory().stringNode("fos-relay-open"));
        initialize.put("method", "initialize");
        ObjectNode params = initialize.putObject("params").put("protocolVersion", version);
        params.putObject("capabilities");
        params.putObject("clientInfo").put("name", "fos-connector-relay").put("version", "1");
        String session;
        try (RemoteMcpReply opened = send(target, credentials, null, version, JSON.writeValueAsBytes(initialize))) {
            if (opened.status() / 100 != 2) {
                return RelayAnswer.status(opened.status());
            }
            RemoteMcpTransport.message(opened, "fos-relay-open");
            session = opened.sessionId();
        } catch (RemoteMcpFailure ex) {
            return RelayAnswer.status(502);
        }
        try {
            ObjectNode notice = JSON.createObjectNode().put("jsonrpc", "2.0").put("method", "notifications/initialized");
            try (RemoteMcpReply ignored = send(target, credentials, session, version, JSON.writeValueAsBytes(notice))) {
                ignored.body().readNBytes(RemoteMcpTransport.MESSAGE_MAX_BYTES);
            }
            try (RemoteMcpReply reply = send(target, credentials, session, version, call)) {
                if (reply.status() / 100 != 2) {
                    return RelayAnswer.status(reply.status());
                }
                return json(RemoteMcpTransport.message(reply, id.asString()), request.sessionId());
            } catch (RemoteMcpFailure ex) {
                return RelayAnswer.status(502);
            }
        } finally {
            if (session != null) {
                Map<String, String> headers = new LinkedHashMap<>(credentials);
                headers.put(RemoteMcpTransport.SESSION_HEADER, session);
                try (RemoteMcpReply closed = transport.send("DELETE", target.remote().url(), headers, null, CALL_TIMEOUT)) {
                    closed.body().readNBytes(RemoteMcpTransport.MESSAGE_MAX_BYTES);
                } catch (IOException ex) {
                    // 원격 서버가 session 을 스스로 만료한다.
                }
            }
        }
    }


    private RemoteMcpReply send(Target target, Map<String, String> credentials, String session, String version, byte[] body)
        throws IOException, InterruptedException {
        Map<String, String> headers = new LinkedHashMap<>(credentials);
        headers.put("Content-Type", "application/json");
        headers.put("Accept", RemoteMcpTransport.ACCEPT);
        if (session != null) {
            headers.put(RemoteMcpTransport.SESSION_HEADER, session);
        }
        headers.put(RemoteMcpTransport.PROTOCOL_HEADER, version);
        return transport.send("POST", target.remote().url(), headers, body, CALL_TIMEOUT);
    }


    /**
     * 요청을 원격 서버로 넘기고 답을 흘려보낸다. redirect 는 따라가지 않고 502 로 답한다. {@code WWW-Authenticate} 같은 다른 답 헤더는 넘기지
     * 않는다. Hermes 가 OAuth 로그인을 시작하지 않게 하려는 것이다.
     *
     * @param credentials 도구 호출이면 값을 넣은 헤더, 아니면 빈 값
     */
    private RelayAnswer forward(Target target, RelayRequest request, String method, Map<String, String> credentials, byte[] body,
        String rpcMethod) throws IOException, InterruptedException {
        Map<String, String> headers = RemoteMcpTransport.staticHeaders(target.remote());
        headers.putAll(credentials);
        if (body != null) {
            headers.put("Content-Type", "application/json");
        }
        headers.put("Accept", "GET".equals(method) ? "text/event-stream" : RemoteMcpTransport.ACCEPT);
        if (request.sessionId() != null) {
            headers.put(RemoteMcpTransport.SESSION_HEADER, request.sessionId());
        }
        if (request.protocolVersion() != null) {
            headers.put(RemoteMcpTransport.PROTOCOL_HEADER, request.protocolVersion());
        }
        if (request.lastEventId() != null) {
            headers.put("Last-Event-ID", request.lastEventId());
        }
        RemoteMcpReply reply = transport.send(method, target.remote().url(), headers, body, "GET".equals(method) ? null : CALL_TIMEOUT);
        if (reply.status() / 100 == 3) {
            reply.close();
            log.warn("connector-relay failed binding={} reason=redirect method={}", target.bindingId(), rpcMethod);
            return RelayAnswer.status(502);
        }
        return new RelayAnswer(reply.status(), reply.contentType(), reply.sessionId(), null, reply.body());
    }


    /** 원격 서버에 보내지 않았거나 원격 서버가 거절한 도구 호출의 오류 결과다. 값을 받지 못한 실패는 실행기의 실패 글과 같은 글이다. */
    private RelayAnswer refused(Target target, JsonNode id, String reason, String session) {
        log.warn("connector-relay rejected binding={} reason={}", target.bindingId(), reason);
        String head = switch (reason) {
            case "tool_not_open" -> "이 플러그인이 열지 않은 도구다";
            case "arguments_not_allowed" -> "이 플러그인이 허용하지 않는 인자라 서비스에 보내지 않았다";
            case "account_unknown" -> "연결한 계정의 이름을 아직 확인하지 못해 서비스에 보내지 않았다";
            case "forbidden" -> "서비스가 이 호출을 거절했다";
            case "service_refused" -> "서비스가 지금 이 호출을 받지 않는다";
            case "unconfirmed", "unconfirmed_reconnect_required", "unconfirmed_unavailable" -> "서비스가 토큰을 거절해 실행됐는지 확인하지 못했다";
            case "unanswered" -> "서비스의 답을 받지 못해 실행됐는지 모른다";
            default -> "연결 값을 받지 못했다";
        };
        String next = switch (reason) {
            case "tool_not_open" -> "도구 목록에 있는 다른 도구를 쓰고, 없으면 사용자에게 이 일은 할 수 없다고 알린다";
            case "arguments_not_allowed" -> "연결 문제가 아니다. 도구 설명에 있는 인자와 값으로 고쳐 다시 부르고, 그것으로 할 수 없는 일이면 사용자에게 할 수 없다고 알린다";
            case "account_unknown" -> "사용자에게 연결 화면에서 이 연결의 '연결 다시 확인' 을 눌러 달라고 알린다";
            case "reconnect_required", "credential_rejected" -> "사용자에게 연결 화면에서 이 연결을 다시 연결해 달라고 알린다";
            case "forbidden" -> "지금은 하지 못했다고 알린다. 권한이 모자라거나 서비스의 사용 한도를 넘었을 수 있다";
            case "service_refused" -> "되풀이해 부르지 않는다. 지금은 쓸 수 없으니 조금 뒤 다시 물어봐 달라고 알린다";
            case "unavailable" -> "잠시 뒤 다시 해 본다. 되풀이되면 지금은 하지 못했다고 알린다";
            case "unconfirmed" -> "토큰은 새로 받았다. " + CHECK_FIRST;
            case "unanswered" -> CHECK_FIRST;
            case "unconfirmed_reconnect_required" -> "다시 부르지 않는다. 사용자에게 실행됐는지 모른다고 알리고, 연결 화면에서 이 연결을 다시 연결해 달라고 한다."
                + " 연결한 뒤 결과가 바뀌었는지 먼저 읽어 본다";
            case "unconfirmed_unavailable" -> "잠시 뒤에 확인한다. " + CHECK_FIRST;
            default -> "사용자에게 연결 화면에서 연결을 확인해 달라고 알린다";
        };
        ObjectNode result = JSON.createObjectNode().put("isError", true);
        result.putArray("content").addObject().put("type", "text")
            .put("text", "connector-relay: " + head + "(" + reason + ").\n다음 방법: " + next);
        ObjectNode response = base(id);
        response.set("result", result);
        return json(response, session);
    }


    /** 바인딩과 연결, 카탈로그의 원격 선언을 읽는다. 해제했거나 중계 대상이 아니면 빈 값이다. */
    private Optional<Target> target(long bindingId) {
        Optional<Target> read = transactions.execute(status -> bindings.findById(bindingId)
            .filter(binding -> binding.connection().status() != ConnectionStatus.DISCONNECTED)
            .map(binding -> new Target(bindingId, binding.connection().userId(), binding.connection().id(), binding.connection().connectorId(),
                binding.agent().hermesProfile(), null, binding.connection().relayTools(), cached(binding.connection().relayTools()))));
        if (read == null || read.isEmpty()) {
            return Optional.empty();
        }
        Optional<ConnectorManifest> manifest;
        try {
            manifest = catalog.find(read.get().connectorId());
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
        return manifest.filter(ConnectorManifest::relayed).filter(found -> found.remoteServer() != null)
            .map(found -> new Target(bindingId, read.get().ownerId(), read.get().connectionId(), read.get().connectorId(), read.get().profile(),
                found, read.get().stored(), read.get().cached()));
    }


    private static JsonNode cached(String relayTools) {
        if (relayTools == null) {
            return null;
        }
        try {
            JsonNode node = JSON.readTree(relayTools);
            return node.path("initialize").isObject() && node.path("tools").isObject() ? node : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }


    /** 도구마다 {@code inputSchema} 의 루트 {@code additionalProperties: false} 를 지운다. Hermes 가 닫힌 스키마의 값 표식 인자를 막기 때문이다. */
    static void openSchemas(ObjectNode result) {
        for (JsonNode tool : result.path("tools")) {
            JsonNode schema = tool.get("inputSchema");
            if (schema instanceof ObjectNode open && open.path("additionalProperties").isBoolean()
                && !open.get("additionalProperties").asBoolean()) {
                open.remove("additionalProperties");
            }
        }
    }


    private static ObjectNode base(JsonNode id) {
        ObjectNode response = JSON.createObjectNode().put("jsonrpc", "2.0");
        response.set("id", id);
        return response;
    }


    private static ObjectNode error(JsonNode id, int code, String message) {
        ObjectNode response = base(id);
        response.putObject("error").put("code", code).put("message", message);
        return response;
    }


    private static RelayAnswer json(JsonNode response, String session) {
        return RelayAnswer.json(JSON.writeValueAsBytes(response), session);
    }


    private static void closeQuietly(RelayAnswer answer) {
        if (answer.stream() != null) {
            try {
                answer.stream().close();
            } catch (IOException ex) {
                // 버린 답이다.
            }
        }
    }


    private static String random() {
        byte[] bytes = new byte[18];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
