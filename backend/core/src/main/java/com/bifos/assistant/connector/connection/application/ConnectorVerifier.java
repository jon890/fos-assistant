package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.connector.connection.application.dto.ConnectorErrors;
import com.bifos.assistant.connector.connection.domain.ConnectorToolPolicies;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.hermes.application.port.DashboardCallFailed;
import com.bifos.assistant.connector.connection.application.dto.ConnectionAccessToken;
import com.bifos.assistant.connector.connection.application.dto.ConnectorLoginRequired;
import com.bifos.assistant.connector.connection.application.dto.ConnectorVerified;
import com.bifos.assistant.connector.connection.application.port.ConnectionOAuth;
import com.bifos.assistant.connector.connection.application.port.ConnectorRelayProbe;
import com.bifos.assistant.connector.connection.domain.ConnectionAuth;
import com.bifos.assistant.connector.connection.domain.ConnectionFields;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.ListedTools;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.domain.ConnectorCallError;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorToolListing;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 연결의 값이 쓸 수 있는지 외부를 불러 확인한다. DB 트랜잭션 밖에서 부른다.
 *
 * <p>확인 도구를 선언한 커넥터는 그 도구를 부른다. 확인 도구가 없는 표준 플러그인({@code schema: 3})은 그 MCP 서버에 붙어
 * {@code tools/list} 가 성공하는지로 확인하고 받은 도구와 읽기 표시를 돌려준다(ADR-20261101 / plugin-without-assistant-json).
 *
 * <p>확인 도구를 선언하지 않은 중계 플러그인은 부를 도구가 없다. {@link #values} 와 {@link #stored} 는 그대로 지나가고, 이어서 원격 서버의 도구
 * 목록을 받는 {@link #relayTools} 가 연결을 확인한다. 목록을 받지 못하면 그쪽이 실패로 끝낸다(ADR-20261120 / connector-oauth).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorVerifier {
    private static final String STEP_TOOL_CALL = "tool-call";
    private static final String STEP_TOOL_LIST = "tool-list";

    private final HermesConnectorClient connector;
    private final ConnectorSecretStore secrets;
    private final ConnectionOAuth oauth;
    private final ConnectorRelayProbe relay;


    /** 후보 값으로 확인한다. 실패하면 공통 어휘에 맞는 오류로 끝낸다. 표준 플러그인이면 받은 도구 목록을, 아니면 null 을 돌려준다. */
    ListedTools values(long userId, ConnectorManifest manifest, Map<String, String> values) {
        ConnectorVerified verified = manifest.schema() == ConnectorToolPolicies.STANDARD_SCHEMA
            ? listed(manifest, () -> connector.listTools(manifest.id(), values))
            : called(manifest, () -> connector.call(manifest.id(), manifest.verifyTool(), values));
        if (verified.failure() != null) {
            throw verified.failure();
        }
        return verified.listed();
    }


    /**
     * 저장한 값으로 확인한다. 값은 요청 본문에 넣고 대시보드는 파일을 읽지 않는다. 실패는 오류로 돌려준다.
     *
     * @param tokenUrl 단추 연결이면 확인 도구가 토큰을 받을 통로 주소. 돌아온 흐름은 대기 표식 주소, 이미 있는 연결은 본 주소다. 붙여 넣은
     * 연결이면 null
     */
    public ConnectorVerified stored(long userId, ConnectorManifest manifest, Map<String, String> values, String tokenUrl) {
        if (manifest.schema() == ConnectorToolPolicies.STANDARD_SCHEMA) {
            return listed(manifest, () -> connector.listTools(manifest.id(), values));
        }
        return called(manifest, () -> connector.call(manifest.id(), manifest.verifyTool(), values, tokenUrl));
    }


    /**
     * 암호문 칸의 값으로 「연결 다시 확인」 을 한다. 풀지 못하면 확인할 수 없는 것으로 끝낸다. 까닭에 값이 섞이지 않게 예외 종류만 남긴다.
     *
     * @param usesOAuth 단추 연결인가. 참이면 본 연결의 토큰 통로 주소를 함께 넣는다
     */
    ConnectorVerified sealed(long userId, ConnectorManifest manifest, long connectionId, boolean usesOAuth) {
        final Map<String, String> values;
        try {
            values = secrets.open(connectionId, userId).orElseThrow(IllegalStateException::new);
        } catch (IllegalStateException ex) {
            warn(STEP_TOOL_CALL, manifest.id(), ex);
            return new ConnectorVerified(ConnectorErrors.unavailable(), null);
        }
        ConnectorVerified verified = stored(userId, manifest, values, usesOAuth ? oauth.tokenUrl(connectionId).orElse("") : null);
        if (verified.failure() != null || !manifest.relayed()) {
            return verified;
        }
        ConnectionAccessToken token = usesOAuth ? oauth.accessToken(connectionId, null) : ConnectionAccessToken.of(null);
        if (token.failure() != null) {
            return new ConnectorVerified(ConnectorErrors.of(token.failure()), null);
        }
        Optional<String> snapshot = relay.snapshot(manifest, values, token.value());
        return snapshot.isEmpty() ? new ConnectorVerified(ConnectorErrors.unavailable(), null)
            : new ConnectorVerified(null, verified.listed(), snapshot.get());
    }


    /**
     * 중계하는 원격 플러그인이면 후보 값으로 원격 서버의 마지막 목록을 받는다. Control Plane 중계가 값 없는 목록 요청을 거절당할 때 답할 것이다
     * (docs/features/platform/user-secret-store/design.md 의 「PR3 원격 중계」). 그 밖의 플러그인은 null 이다.
     *
     * @param accessToken 단추 연결이면 방금 받은 access token. 직접 입력이면 null
     * @throws com.bifos.assistant.shared.error.ApiException 원격 서버에 붙지 못했다. 중계도 붙지 못하므로 쓸 수 없는 값이다
     */
    public String relayTools(ConnectorManifest manifest, Map<String, String> values, String accessToken) {
        if (!manifest.relayed()) {
            return null;
        }
        return relay.snapshot(manifest, values, accessToken).orElseThrow(ConnectorErrors::unavailable);
    }


    /** 작성 중인 값으로 선택지 도구를 부르고 성공 결과를 돌려준다. 실패는 공통 어휘에 맞는 오류 코드로 끝낸다. */
    JsonNode option(long userId, ConnectorManifest manifest, String tool, Map<String, String> values) {
        final CallResult result;
        try {
            result = connector.call(manifest.id(), tool, values);
        } catch (RuntimeException ex) {
            warn(STEP_TOOL_CALL, manifest.id(), ex);
            throw ConnectorErrors.unavailable();
        }
        if (!result.ok()) {
            throw ConnectorErrors.of(result.error());
        }
        return result.result();
    }


    /** 이 연결과 브리핑 선언의 값으로 줄 도구를 한 번 부른다. */
    public CallResult briefing(ConnectorConnection connection, ConnectorManifest manifest) {
        return callStored(connection, manifest, manifest.briefing().tool());
    }


    /**
     * 연결한 계정 자신의 주소다. 확인 도구를 저장한 값으로 불러 {@code file_send.address} 가 가리키는 칸을 읽는다.
     *
     * @throws ApiException 확인 도구가 실패했거나 주소를 주지 않았다
     */
    public String ownAddress(ConnectorConnection connection, ConnectorManifest manifest) {
        final CallResult result;
        try {
            result = callStored(connection, manifest, manifest.verifyTool());
        } catch (RuntimeException ex) {
            warn(STEP_TOOL_CALL, manifest.id(), ex);
            throw ConnectorErrors.unavailable();
        }
        if (!result.ok()) {
            throw ConnectorErrors.of(result.error());
        }
        String address = result.result().path(manifest.fileSend().address()).asString("");
        if (address.isBlank()) {
            throw ConnectorErrors.unavailable();
        }
        return address;
    }


    /**
     * 파일 하나를 연결한 계정 자신에게 한 번 보낸다.
     *
     * @param address 보내기 직전에 읽은 본인 주소. 그사이 계정이 바뀌었는지 플러그인이 대조할 때만 쓴다
     * @throws ApiException 보내지 않은 것이 분명하다
     * @throws com.bifos.assistant.hermes.application.port.ConnectorExecutionUnknown 보냈는지 모른다. 다시 보내지 않는다
     */
    public void sendFile(
        ConnectorConnection connection, ConnectorManifest manifest, String address, String name, String type, byte[] content) {
        Map<String, String> values = (connection.valuesInBody() ? secrets.open(connection) : Optional.<Map<String, String>>empty())
            .orElseThrow(ConnectorErrors::unavailable);
        CallResult result = connector.sendFile(manifest.id(), address, name, type, content, values, tokenUrl(connection));
        if (!result.ok()) {
            throw ConnectorErrors.of(result.error());
        }
    }


    /**
     * 실행 밖에서 그 연결의 값으로 도구 하나를 부른다. 암호문의 값과 통로 주소를 본문에 넣는다. 암호문이 없는 연결은 부르지 않는다. 보관 파일로
     * 부르던 옛 갈래는 지웠다(docs/features/platform/user-secret-store/design.md 의 「PR3 원격 중계」).
     */
    CallResult callStored(ConnectorConnection connection, ConnectorManifest manifest, String tool) {
        Optional<Map<String, String>> values = connection.valuesInBody() ? secrets.open(connection) : Optional.empty();
        if (values.isEmpty()) {
            return CallResult.failure(ConnectorCallError.UNAVAILABLE);
        }
        return connector.call(manifest.id(), tool, values.get(), tokenUrl(connection));
    }


    /** 단추 연결이면 본 연결의 토큰 통로 주소다. 주소를 만들 수 없으면 빈 값이고, 붙여 넣은 연결이면 null 이다. */
    String tokenUrl(ConnectorConnection connection) {
        return connection.fields().auth().usesOAuth() ? oauth.tokenUrl(connection.id()).orElse("") : null;
    }


    /**
     * 단추 연결을 시작할 때 함께 받은 단추 밖 칸 값을 등록과 같이 검사하고 채운 칸만 남긴다. 위 하위 기능 {@code connector.oauth} 가 부른다.
     */
    public Map<String, String> oauthValues(ConnectorManifest manifest, Map<String, String> values, ConnectionAuth auth) {
        return ConnectorValues.validated(manifest, values, auth);
    }


    /** 단추 연결이 만들어지면 저장할 칸 값이다. 비밀 칸은 앞부분만 남는다. */
    public ConnectionFields oauthFields(ConnectorManifest manifest, Map<String, String> accepted, ConnectionAuth auth) {
        return ConnectorValues.stored(manifest, accepted, auth);
    }


    /** @param call 확인 도구를 부른다. 확인 도구가 없으면 부르지 않는다 */
    private static ConnectorVerified called(ConnectorManifest manifest, Supplier<CallResult> call) {
        if (manifest.verifyTool() == null) {
            // 중계하지 않으면 뒤에 받을 도구 목록도 없어 확인할 길이 없다.
            return new ConnectorVerified(manifest.relayed() ? null : ConnectorErrors.unavailable(), null);
        }
        final CallResult result;
        try {
            result = call.get();
        } catch (RuntimeException ex) {
            warn(STEP_TOOL_CALL, manifest.id(), ex);
            return new ConnectorVerified(ConnectorErrors.unavailable(), null);
        }
        if (result == null) {
            return new ConnectorVerified(ConnectorErrors.unavailable(), null);
        }
        if (result.ok()) {
            // 확인 도구가 로그인 화면에서 멈췄다. 성공으로 읽지 않고 탭과 함께 로그인이 필요하다고 알린다
            // 로그인으로 이어 갈 수 없는 화면(기기 확인 등)에서 멈춘 결과도 성공이 아니다. 연결을 저장하지 않는다
            ApiException stopped = ConnectorLoginRequired.of(result.result())
                .<ApiException>map(login -> login)
                .orElseGet(() -> ConnectorLoginRequired.stoppedForHuman(result.result()) ? ConnectorErrors.unavailable() : null);
            return new ConnectorVerified(stopped, null);
        }
        return new ConnectorVerified(ConnectorErrors.of(result.error()), null);
    }


    private static ConnectorVerified listed(ConnectorManifest manifest, Supplier<ConnectorToolListing> list) {
        final ConnectorToolListing listing;
        try {
            listing = list.get();
        } catch (RuntimeException ex) {
            warn(STEP_TOOL_LIST, manifest.id(), ex);
            return new ConnectorVerified(ConnectorErrors.unavailable(), null);
        }
        if (!listing.ok()) {
            return new ConnectorVerified(ConnectorErrors.of(listing.error()), null);
        }
        return new ConnectorVerified(null, new ListedTools(listing.tools()));
    }


    /**
     * 실패한 단계와 커넥터 번호와 예외 종류만 남긴다. 예외 메시지와 원격 응답에는 칸 값이 섞일 수 있어 적지 않는다. 대시보드 호출 실패는
     * 비밀이 아닌 까닭(HTTP 상태, 시간 초과, 연결 실패, 틀린 칸 이름)을 함께 남긴다.
     */
    static void warn(String step, String connectorId, RuntimeException ex) {
        log.warn("connector {} failed at {}: {}", connectorId, step, DashboardCallFailed.describe(ex));
    }
}
