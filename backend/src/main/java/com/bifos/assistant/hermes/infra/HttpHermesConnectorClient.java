package com.bifos.assistant.hermes.infra;

import static com.bifos.assistant.hermes.infra.DashboardFields.requireText;
import static com.bifos.assistant.hermes.infra.DashboardFields.requiredBoolean;
import static com.bifos.assistant.hermes.infra.DashboardFields.requiredText;
import static com.bifos.assistant.hermes.infra.DashboardFields.text;

import com.bifos.assistant.hermes.application.port.DashboardCallFailed;
import com.bifos.assistant.hermes.application.port.ConnectorProfileRejected;
import com.bifos.assistant.hermes.application.port.ConnectorSandboxUnavailable;
import com.bifos.assistant.hermes.application.port.ConnectorRequestValuesSource;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesRequestRejected;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorApprovedExecution;
import com.bifos.assistant.hermes.application.dto.ConnectorCallError;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.VaultAccess;
import com.bifos.assistant.hermes.application.dto.ConnectorToolListing;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import com.bifos.assistant.hermes.application.port.ConnectorInstallConflict;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * connector 요청은 비밀값을 포함하므로 원격 오류 본문이나 cause 를 로그와 예외에 남기지 않는다. 실패는 HTTP 상태와 시간 초과, 연결 실패,
 * 틀린 칸 이름 같은 비밀이 아닌 까닭만 담은 {@link DashboardCallFailed} 다.
 */
@Slf4j
@Component
public class HttpHermesConnectorClient implements HermesConnectorClient {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String AUTHORIZATION = "Authorization";
    private static final String PROFILE = "profile";
    private static final String PLUGIN = "plugin";
    private static final String ENABLED = "enabled";
    private static final String RESTART_REQUIRED = "restart_required";
    private static final String VAULT = "vault";
    private static final String CONNECTOR = "connector";
    private static final String TOOL = "tool";
    private static final String VAULT_PATH = "/api/connector-vault";
    private static final int HTTP_CONFLICT = 409;
    private static final int HTTP_UNAUTHORIZED = 401;
    /** 실행 경로의 읽기 제한이다. 대시보드의 실행 제한 60초보다 길어야 대시보드가 내는 시간 초과 응답을 받는다. */
    private static final Duration EXECUTE_READ_TIMEOUT = Duration.ofSeconds(75);
    /** 실행 경로가 호출을 실행하지 않고 거절했다는 뜻의 상태다. */
    private final RestClient client;

    private final RestClient executeClient;
    private final RestClient prepareClient;
    private final String baseUrl;
    private final String token;
    private final SandboxAttachmentDirectory attachmentDirectory;
    /** 실행 밖 호출의 본문에 넣을 연결 값을 찾는다. 없으면 값 없이 보낸다. */
    private final ObjectProvider<ConnectorRequestValuesSource> requestValues;


    /** 연결 값을 넣지 않는 클라이언트다. 대시보드 응답만 보는 테스트가 쓴다. */
    public HttpHermesConnectorClient(HermesProperties properties, SandboxAttachmentDirectory attachmentDirectory) {
        this(properties, attachmentDirectory, null);
    }


    @Autowired
    public HttpHermesConnectorClient(
        HermesProperties properties,
        SandboxAttachmentDirectory attachmentDirectory,
        ObjectProvider<ConnectorRequestValuesSource> requestValues) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout());
        factory.setReadTimeout(properties.readTimeout());
        this.client = RestClient.builder().requestFactory(factory).build();
        SimpleClientHttpRequestFactory executeFactory = new SimpleClientHttpRequestFactory();
        executeFactory.setConnectTimeout(properties.connectTimeout());
        executeFactory.setReadTimeout(EXECUTE_READ_TIMEOUT);
        // 읽기 제한만 다르다. 나머지 구성은 위의 클라이언트와 함께 쓴다.
        this.executeClient = client.mutate().requestFactory(executeFactory).build();
        this.prepareClient = HttpHermesConnectorGuard.prepareClient(client, properties);
        this.baseUrl = properties.dashboardBaseUrl().replaceAll("/$", "");
        this.token = properties.dashboardToken();
        this.attachmentDirectory = attachmentDirectory;
        this.requestValues = requestValues;
    }


    @Override
    public List<ConnectorManifest> readCatalog() {
        JsonNode body = request(() -> ConnectorCatalogTools.parseCatalog(client.get()
            // 표준 플러그인(`schema: 3`)은 청한 쪽에만 실린다. 옛 Control Plane 은 확인 도구가 없는 항목을 읽지 못한다(rule-66).
            .uri(baseUrl + "/api/connectors/catalog?include=standard")
            .header(AUTHORIZATION, bearer())
            .retrieve()
            .body(String.class)));
        List<ConnectorManifest> manifests = new ArrayList<>();
        for (JsonNode item : body) {
            manifests.add(ConnectorCatalogDecoder.read(item));
        }
        return List.copyOf(manifests);
    }


    @Override
    public CallResult call(String connectorId, String tool, Map<String, String> values, String ownerBrowser) {
        return postCall(connectorId, HermesConnectorBodies.withOwnerBrowser(Map.of(TOOL, tool, "values", values), ownerBrowser));
    }


    @Override
    public CallResult call(String connectorId, String tool, Map<String, String> values, String ownerBrowser, String oauthTokenUrl) {
        if (oauthTokenUrl == null) {
            return call(connectorId, tool, values, ownerBrowser);
        }
        return postCall(connectorId, HermesConnectorBodies.withOwnerBrowser(
            Map.of(TOOL, tool, "values", values, "oauth_token_url", oauthTokenUrl), ownerBrowser));
    }


    @Override
    public CallResult callWithVault(String connectorId, String tool, String vault, String ownerBrowser, VaultAccess oauth) {
        Map<String, Object> body = HermesConnectorBodies.withOAuth(Map.of(TOOL, tool, VAULT, vault), oauth);
        return postCall(connectorId, HermesConnectorBodies.withOwnerBrowser(body, ownerBrowser));
    }


    private CallResult postCall(String connectorId, Map<String, Object> request) {
        JsonNode body = request(() -> client.post()
            .uri(baseUrl + "/api/connectors/{id}/call", connectorId)
            .header(AUTHORIZATION, bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .body(request)
            .retrieve()
            .body(JsonNode.class));
        return HermesConnectorReplies.callResult(body);
    }


    @Override
    public ConnectorToolListing listTools(String connectorId, Map<String, String> values) {
        return HttpHermesConnectorToolList.post(client, baseUrl, token, connectorId, Map.of("values", values));
    }


    @Override
    public ConnectorToolListing listToolsWithVault(String connectorId, String vault) {
        return HttpHermesConnectorToolList.post(client, baseUrl, token, connectorId, Map.of(VAULT, vault));
    }


    @Override
    public void putVault(String vault, String connectorId, Map<String, String> values) {
        JsonNode body = request(() -> client.put()
            .uri(baseUrl + VAULT_PATH)
            .header(AUTHORIZATION, bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of(VAULT, vault, CONNECTOR, connectorId, "values", values))
            .retrieve()
            .body(JsonNode.class));
        if (!requiredBoolean(body, "ok")) {
            throw DashboardCallFailed.malformed("ok");
        }
    }


    @Override
    public boolean deleteVault(String vault) {
        JsonNode body = request(() -> client.method(HttpMethod.DELETE)
            .uri(baseUrl + VAULT_PATH)
            .header(AUTHORIZATION, bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of(VAULT, vault))
            .retrieve()
            .body(JsonNode.class));
        return requiredBoolean(body, "changed");
    }


    /**
     * 성공 응답만 결과로 읽는다. 시간 초과, 끊긴 연결, 서버 오류, 읽을 수 없는 본문은 실행됐는지 알 수 없는 것이다.
     *
     * <p>인자는 글자가 아니라 JSON 값으로 보낸다. 바이트는 승인한 글과 달라질 수 있고 값은 같다.
     */
    @Override
    public CallResult execute(String profile, String connectorId, String hermesTool, String argsJson) {
        JsonNode args = HermesConnectorBodies.arguments(argsJson);
        if (args == null) {
            // 보내지 않았으므로 실행되지 않은 것이 분명하다.
            return CallResult.failure(ConnectorCallError.INVALID_INPUT);
        }
        ObjectNode body = MAPPER.createObjectNode();
        body.put(PROFILE, profile);
        body.put("hermes_tool", hermesTool);
        body.set("args", args);
        HermesConnectorBodies.putValues(body, HermesConnectorBodies.lookup(requestValues, profile, connectorId));
        return HttpHermesConnectorGuard.execute(executeClient, baseUrl, token, connectorId, body);
    }


    @Override
    public CallResult prepare(String profile, String connectorId, String hermesTool, String argsJson) {
        return HttpHermesConnectorGuard.prepare(
            prepareClient, baseUrl, token, connectorId, withValues(HttpHermesConnectorGuard.body(profile, hermesTool, argsJson), profile, connectorId));
    }


    @Override
    public CallResult executeApproved(
        String profile, String connectorId, String hermesTool, ConnectorApprovedExecution execution) {
        return HttpHermesConnectorGuard.execute(
            executeClient, baseUrl, token, connectorId,
            withValues(HttpHermesConnectorGuard.approved(profile, hermesTool, execution), profile, connectorId));
    }


    /** 만든 본문에 그 바인딩의 연결 값을 넣는다. 본문을 만들지 못했으면(null) 그대로 둔다. */
    private ObjectNode withValues(ObjectNode body, String profile, String connectorId) {
        if (body != null) {
            HermesConnectorBodies.putValues(body, HermesConnectorBodies.lookup(requestValues, profile, connectorId));
        }
        return body;
    }


    @Override
    public InstallResult bindConnector(
        String profile, String connectorId, String vault, String sandboxOwner, String ownerBrowser) {
        return bindConnector(profile, connectorId, vault, sandboxOwner, ownerBrowser, null);
    }


    @Override
    public InstallResult bindConnector(
        String profile,
        String connectorId,
        String vault,
        String sandboxOwner,
        String ownerBrowser,
        JsonNode guard) {
        return bindConnector(profile, connectorId, vault, sandboxOwner, ownerBrowser, guard, false);
    }


    @Override
    public InstallResult bindConnector(
        String profile,
        String connectorId,
        String vault,
        String sandboxOwner,
        String ownerBrowser,
        JsonNode guard,
        boolean cycleOff) {
        return bindConnector(profile, connectorId, vault, sandboxOwner, ownerBrowser, guard, cycleOff, null);
    }


    @Override
    public InstallResult bindConnector(
        String profile,
        String connectorId,
        String vault,
        String sandboxOwner,
        String ownerBrowser,
        JsonNode guard,
        boolean cycleOff,
        BindValues values) {
        // 대시보드는 주인의 첨부 디렉터리를 만들지 않고 링크 없이 있는지만 본다(ADR-091, ADR-20261007 connector-owner-attachments).
        // 만들기는 최선 노력이다. 첨부를 선언하지 않은 커넥터의 붙이기가 첨부 루트 문제로 멈추지 않게 하고, 선언한 커넥터는
        // 대시보드가 디렉터리를 확인하지 못해 409 로 거절하므로 경계는 그대로다.
        try {
            attachmentDirectory.ensure(sandboxOwner);
        } catch (HermesRequestRejected ex) {
            log.warn("커넥터 주인의 첨부 디렉터리를 만들지 못해 확인을 대시보드에 맡긴다 profile={} connector={}", profile, connectorId);
        }
        return refusable(
            HermesConnectorBodies.withOwnerBrowser(
                Map.of(
                    PROFILE,
                    profile,
                    PLUGIN,
                    connectorId,
                    ENABLED,
                    true,
                    "bind",
                    HermesConnectorBodies.bind(vault, guard, cycleOff, values),
                    "sandbox_owner",
                    sandboxOwner),
                ownerBrowser),
            profile,
            connectorId,
            true);
    }


    @Override
    public InstallResult unbindConnector(String profile, String connectorId, String sandboxOwner) {
        return refusable(
            Map.of(PROFILE, profile, PLUGIN, connectorId, ENABLED, false, "sandbox_owner", sandboxOwner), profile, connectorId, false);
    }


    /**
     * 설치 요청을 보내고 거절을 안내가 다른 예외로 나눈다. 409 는 본문의 {@code code} 칸만 읽어
     * {@code sandbox_unavailable} 이면 {@link ConnectorSandboxUnavailable}, 그 밖이면 {@link ConnectorInstallConflict} 다.
     * 401 은 {@link ConnectorProfileRejected} 이고, 그 밖의 실패는 원문 없이 까닭만 담은 {@link DashboardCallFailed} 다.
     */
    private InstallResult refusable(Map<String, Object> request, String profile, String connectorId, boolean enabled) {
        final JsonNode body;
        try {
            body = client.put()
                .uri(baseUrl + "/api/connectors")
                .header(AUTHORIZATION, bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(JsonNode.class);
        } catch (HttpClientErrorException ex) {
            int status = ex.getStatusCode().value();
            if (status == HTTP_CONFLICT) {
                throw HermesConnectorReplies.sandboxOrConflict(ex);
            }
            if (status == HTTP_UNAUTHORIZED) {
                throw new ConnectorProfileRejected();
            }
            throw DashboardCallFailed.httpStatus(status);
        } catch (RestClientException ex) {
            throw HermesCallFailure.dashboard(ex);
        }
        if (body == null) {
            throw DashboardCallFailed.emptyBody();
        }
        return HermesConnectorReplies.installResult(body, profile, connectorId, enabled);
    }


    @Override
    public ConnectorState readConnector(String profile, String connectorId) {
        JsonNode response = request(() -> client.get()
            .uri(baseUrl + "/api/connectors?profile={profile}", profile)
            .header(AUTHORIZATION, bearer())
            .retrieve()
            .body(JsonNode.class));
        JsonNode connectors = response.get("connectors");
        requireText(response, PROFILE, profile);
        if (connectors == null || !connectors.isArray()) {
            throw DashboardCallFailed.malformed("connectors");
        }
        JsonNode hook = response.get("policy_hook");
        boolean policyHook = hook != null && hook.isBoolean() && hook.asBoolean();
        JsonNode guard = response.get("tool_guard");
        boolean toolGuard = guard != null && guard.isBoolean() && guard.asBoolean();
        for (JsonNode item : connectors) {
            if (connectorId.equals(text(item, PLUGIN))) {
                String mode = requiredText(item, "mode");
                if (!MODE_BIND.equals(mode)) {
                    throw DashboardCallFailed.malformed("mode");
                }
                return new ConnectorState(
                    profile,
                    requiredBoolean(item, ENABLED),
                    requiredBoolean(item, "configured"),
                    false,
                    policyHook,
                    mode,
                    HttpHermesConnectorGuard.supportState(item.get("execution_guard")),
                    toolGuard,
                    item.has("skipped_skills")
                        ? ConnectorSkippedSkillsDecoder.read(item.get("skipped_skills"), connectorId)
                        : null);
            }
        }
        // 대시보드는 운영 목록에도 없고 소유 기록도 없는 plugin 을 목록에 넣지 않는다. 설치되지 않은 것이다.
        // 응답 모양이 틀린 것은 위에서 예외로 끝났으므로 여기 오는 것은 모양이 맞는 응답뿐이다.
        return new ConnectorState(profile, false, false, false, policyHook, MODE_BIND, null, toolGuard);
    }


    @Override
    public ProbeResult probe(String profile, String mcpServer) {
        JsonNode response = request(() -> client.post()
            .uri(baseUrl + "/api/mcp/servers/{server}/test?profile={profile}", mcpServer, profile)
            .header(AUTHORIZATION, bearer())
            .retrieve()
            .body(JsonNode.class));
        JsonNode tools = response.get("tools");
        if (tools == null || !tools.isArray()) {
            throw DashboardCallFailed.malformed("tools");
        }
        List<String> names = new ArrayList<>();
        for (JsonNode tool : tools) {
            names.add(requiredText(tool, "name"));
        }
        boolean ok = requiredBoolean(response, "ok");
        return new ProbeResult(ok, List.copyOf(names), ok ? null : probeFailure(response.get("error")));
    }


    /**
     * probe 오류 글을 정해 둔 까닭 낱말로 바꾼다. 글은 서버 출력과 예외 본문이 섞일 수 있어 옮기지 않는다. 실행기가 곧바로 끝나면 연결이 닫힌
     * 것으로 보인다(docs/features/platform/user-secret-store/design.md 의 「배포 때 옮기기」).
     */
    static String probeFailure(JsonNode error) {
        if (error == null || !error.isString() || error.stringValue().isBlank()) {
            return ProbeResult.FAILURE_UNKNOWN;
        }
        String text = error.stringValue().toLowerCase(Locale.ROOT);
        if (text.contains("oauth")) {
            return "oauth_required";
        }
        if (text.contains("timed out") || text.contains("timeout")) {
            return "timeout";
        }
        if (text.contains("connection closed") || text.contains("closedresourceerror") || text.contains("brokenresourceerror")) {
            return "connection_closed";
        }
        if (text.contains("no such file") || text.contains("not found") || text.contains("filenotfounderror")) {
            return "command_not_found";
        }
        return "error";
    }


    @Override
    public boolean putEnv(String profile, String key, String value) {
        JsonNode body = request(() -> client.put()
            .uri(baseUrl + "/api/env")
            .header(AUTHORIZATION, bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of(PROFILE, profile, "key", key, "value", value))
            .retrieve()
            .body(JsonNode.class));
        requireText(body, PROFILE, profile);
        requireText(body, "key", key);
        return requiredBoolean(body, RESTART_REQUIRED);
    }


    @Override
    public boolean deleteEnv(String profile, String key) {
        try {
            ResponseEntity<String> response = client.method(HttpMethod.DELETE)
                .uri(baseUrl + "/api/env")
                .header(AUTHORIZATION, bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(PROFILE, profile, "key", key))
                .retrieve()
                .onStatus(status -> status.value() == 404, (request, ignored) -> {
                })
                .toEntity(String.class);
            if (response.getStatusCode().value() == 404) {
                return false;
            }
            if (response.getBody() == null) {
                throw DashboardCallFailed.emptyBody();
            }
            JsonNode body = MAPPER.readTree(response.getBody());
            requireText(body, PROFILE, profile);
            requireText(body, "key", key);
            return requiredBoolean(body, RESTART_REQUIRED);
        } catch (DashboardCallFailed ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw HermesCallFailure.dashboard(ex);
        } catch (RuntimeException ex) {
            // 본문 JSON 을 읽지 못한 것이다. 원문이 섞일 수 있어 cause 를 넘기지 않는다.
            throw DashboardCallFailed.malformed("body");
        }
    }


    private String bearer() {
        return "Bearer " + token;
    }


    private static JsonNode request(Supplier<JsonNode> call) {
        try {
            JsonNode body = call.get();
            if (body == null) {
                throw DashboardCallFailed.emptyBody();
            }
            return body;
        } catch (DashboardCallFailed ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw HermesCallFailure.dashboard(ex);
        } catch (IllegalStateException ex) {
            throw DashboardCallFailed.malformed("body");
        }
    }
}
