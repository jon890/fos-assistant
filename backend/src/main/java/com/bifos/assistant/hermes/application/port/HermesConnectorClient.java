package com.bifos.assistant.hermes.application.port;

import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorApprovedExecution;
import com.bifos.assistant.hermes.application.dto.ConnectorCallError;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.VaultAccess;
import com.bifos.assistant.hermes.application.dto.ConnectorToolListing;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * 대시보드 plugin 의 커넥터 경로를 부른다.
 *
 * <p>커넥터의 이름과 env 이름과 서버 이름을 갖지 않는다. 모두 호출하는 쪽이 카탈로그에서 꺼내 준다(ADR-20261204 / connector-generic-connection).
 * 응답 모양이 틀리거나 호출이 실패하면 원문 없는 {@link IllegalStateException} 을 던진다.
 */
public interface HermesConnectorClient {
    /** 바인딩 설치의 방식 이름이다. 소유 기록의 {@code mode} 와 같다. */
    String MODE_BIND = "bind";

    /** 플러그인 없이 profile 단위의 설치 상태만 읽을 때 넘기는 이름이다. 플러그인 id 형식에 맞지 않아 어느 플러그인과도 겹치지 않는다. */
    String NO_CONNECTOR = "-";


    /**
     * 그 profile 의 설치 상태다.
     *
     * @param policyHook 그 profile 의 도구 호출이 정책 판정을 거치는가. 대시보드가 참이라고 답했을 때만 참이다
     * @param mode 설치 방식. {@link #MODE_BIND} 여야 한다
     * @param toolGuard 그 profile 의 {@code fos-ctx} 가 사건 실행의 도구 판정을 하는 묶음과 같은가(ADR-20261105 / event-watch). 대시보드가
     * 참이라고 답했을 때만 참이다. 옛 대시보드는 이 칸을 내지 않는다
     * @param skippedSkills 지금 profile 기준으로 설치되지 않은 에이전트용 스킬과 까닭. 대시보드가 칸을 내지 않았으면 null 이다.
     * 빈 목록은 빠진 스킬이 없다는 뜻이라 null 과 구분한다
     */
    record ConnectorState(
        String profile,
        boolean enabled,
        boolean configured,
        boolean restartRequired,
        boolean policyHook,
        String mode,
        JsonNode executionGuard,
        boolean toolGuard,
        List<SkippedSkill> skippedSkills) {

        public ConnectorState {
            skippedSkills = skippedSkills == null ? null : List.copyOf(skippedSkills);
        }


        /** 빠진 스킬을 모르는 상태다. {@code skippedSkills} 는 null 이다. */
        public ConnectorState(
            String profile,
            boolean enabled,
            boolean configured,
            boolean restartRequired,
            boolean policyHook,
            String mode,
            JsonNode executionGuard,
            boolean toolGuard) {
            this(profile, enabled, configured, restartRequired, policyHook, mode, executionGuard, toolGuard, null);
        }


        /** 도구 판정을 모르는 상태다. {@code toolGuard} 는 거짓이다. */
        public ConnectorState(
            String profile,
            boolean enabled,
            boolean configured,
            boolean restartRequired,
            boolean policyHook,
            String mode,
            JsonNode executionGuard) {
            this(profile, enabled, configured, restartRequired, policyHook, mode, executionGuard, false);
        }


        /**
         * 그 profile 의 파일로 보아 사건 실행을 열 수 있는 설치인가. 켜졌고 설정됐고 정책 hook 과 도구 판정이 그 profile 에 있다. 떠 있는
         * gateway 가 새 파일을 읽었는지는 알지 못한다. 재시작 대기는 Control Plane 의 바인딩 줄이 갖는다.
         */
        public boolean guardsEventRuns() {
            return enabled && configured && policyHook && toolGuard && MODE_BIND.equals(mode);
        }


        /** 기존 상태 생성자는 보호 지원이 없는 상태다. */
        public ConnectorState(
            String profile,
            boolean enabled,
            boolean configured,
            boolean restartRequired,
            boolean policyHook,
            String mode) {
            this(profile, enabled, configured, restartRequired, policyHook, mode, null);
        }
    }

    /**
     * 설치 요청의 결과다.
     *
     * @param restartRequired 대시보드가 답한 재시작 필요. 설치된 연결에는 늘 참이다
     * @param pluginUpdated 설치가 그 profile 의 hook plugin 파일을 바꿨는가. 떠 있는 gateway 가 옛 코드를 쥐고 있을
     * 수 있다는 뜻이다. 옛 대시보드 plugin 은 이 칸을 내지 않고, 없으면 거짓이다
     * @param reloadPending 바인딩 설치가 재시작 없이 공유 gateway 의 MCP 설정 맞추기 주기에 반영될 것을 바꿨는가
     * (ADR-20261007 / connector-live-reload). 옛 대시보드 plugin 은 이 칸을 내지 않고, 없으면 거짓이다
     * @param cycleAvailable 재시작이 필요한 까닭이 그 서버만 껐다 켜서 풀리는 것뿐인가(ADR-20261120 / connector-auto-apply).
     * 옛 대시보드 plugin 은 이 칸을 내지 않고, 없으면 거짓이다
     * @param cycleOff 그 서버가 설정에서 꺼진 채 남았는가. 옛 대시보드 plugin 은 이 칸을 내지 않고, 없으면 거짓이다
     * @param skippedSkills 붙이기가 설치하지 못한 에이전트용 스킬과 까닭(ADR-20261120 / plugin-agent-skills). 떼기와 옛 대시보드
     * plugin 은 이 칸을 내지 않고, 없으면 빈 목록이다
     */
    record InstallResult(
        boolean restartRequired,
        boolean pluginUpdated,
        boolean reloadPending,
        boolean cycleAvailable,
        boolean cycleOff,
        List<SkippedSkill> skippedSkills) {

        public InstallResult {
            skippedSkills = skippedSkills == null ? List.of() : List.copyOf(skippedSkills);
        }


        /** 빠진 스킬을 모르는 설치 결과다. */
        public InstallResult(
            boolean restartRequired, boolean pluginUpdated, boolean reloadPending, boolean cycleAvailable, boolean cycleOff) {
            this(restartRequired, pluginUpdated, reloadPending, cycleAvailable, cycleOff, List.of());
        }


        /** 반영 예정을 모르는 설치 결과다. {@code reloadPending} 은 거짓이다. */
        public InstallResult(boolean restartRequired, boolean pluginUpdated) {
            this(restartRequired, pluginUpdated, false);
        }


        /** 껐다 켜기를 모르는 설치 결과다. 두 칸은 거짓이다. */
        public InstallResult(boolean restartRequired, boolean pluginUpdated, boolean reloadPending) {
            this(restartRequired, pluginUpdated, reloadPending, false, false);
        }
    }

    /**
     * 설치하지 못한 에이전트용 스킬 하나다.
     *
     * @param name 스킬 이름
     * @param reasons 대시보드가 정한 까닭 낱말. Control Plane 은 뜻을 묶지 않고 그대로 옮긴다
     */
    record SkippedSkill(String name, List<String> reasons) {

        public SkippedSkill {
            reasons = List.copyOf(reasons);
        }
    }

    /**
     * MCP 서버 probe 의 답이다.
     *
     * @param failure 실패한 probe 의 까닭 분류(예: {@code connection_closed}, {@code timeout}). 대시보드가 낸 오류 글은 서버의 출력이 섞일 수
     * 있어 담지 않고 정해 둔 낱말 하나로만 옮긴다. 성공했으면 null 이다
     */
    record ProbeResult(boolean ok, List<String> tools, String failure) {

        /** 까닭을 모르는 답이다. 실패면 {@link #FAILURE_UNKNOWN} 이다. */
        public ProbeResult(boolean ok, List<String> tools) {
            this(ok, tools, ok ? null : FAILURE_UNKNOWN);
        }


        /** 실패했는데 대시보드가 까닭을 내지 않았다. */
        public static final String FAILURE_UNKNOWN = "unknown";
    }

    /**
     * 바인딩 설치에 값의 자리를 알리는 칸이다(docs/features/platform/user-secret-store/design.md 의 「실행기 정의」, 「PR3 원격 중계」). 셋 가운데
     * 하나만 있다.
     *
     * @param valuesUrl 로컬 플러그인의 값 받기 주소. 대시보드가 값 없는 중계 정의를 쓴다
     * @param values 칸 없는 원격 플러그인의 값(빈 값). 대시보드가 지금처럼 원격 정의를 쓴다
     * @param relayUrl 칸 있는 원격 플러그인의 Control Plane 중계 주소. 대시보드가 헤더 없는 중계 정의를 쓰고 {@code .env} 사본을 지운다
     */
    record BindValues(String valuesUrl, Map<String, String> values, String relayUrl) {

        public BindValues {
            int given = (valuesUrl == null ? 0 : 1) + (values == null ? 0 : 1) + (relayUrl == null ? 0 : 1);
            if (given != 1) {
                throw new IllegalArgumentException("exactly one of valuesUrl, values and relayUrl is required");
            }
            values = values == null ? null : Map.copyOf(values);
        }


        public BindValues(String valuesUrl, Map<String, String> values) {
            this(valuesUrl, values, null);
        }


        /** 칸 있는 원격 플러그인의 중계 주소로 설치한다. */
        public static BindValues relay(String relayUrl) {
            return new BindValues(null, null, relayUrl);
        }


        /** 값을 문자열 표현에 넣지 않는다. */
        @Override
        public String toString() {
            return valuesUrl != null ? "BindValues[valuesUrl]" : relayUrl != null ? "BindValues[relayUrl]" : "BindValues[values]";
        }
    }


    /** 운영 목록에 있고 검증을 통과한 커넥터의 manifest 다. 요청마다 대시보드에서 읽는다. */
    List<ConnectorManifest> readCatalog();


    /**
     * 후보 값으로 선택지 도구나 확인 도구를 한 번 부른다. 대시보드는 값을 저장하지 않는다.
     *
     * @param ownerBrowser 요청자의 호출 표식을 실은 브라우저 중계 주소(ADR-20261008 / browser-gateway-token). null 이면 본문에
     * 키를 싣지 않는다. 사용자 브라우저를 쓰는 커넥터에만 넘긴다
     */
    CallResult call(String connectorId, String tool, Map<String, String> values, String ownerBrowser);


    /**
     * {@link #call} 과 같고 단추 연결의 토큰 통로 주소를 함께 보낸다({@code oauth_token_url}). 주소가 null 이면 {@link #call} 과 같다.
     */
    default CallResult call(String connectorId, String tool, Map<String, String> values, String ownerBrowser, String oauthTokenUrl) {
        if (oauthTokenUrl != null) {
            throw new IllegalStateException();
        }
        return call(connectorId, tool, values, ownerBrowser);
    }


    /**
     * 보관 파일의 값으로 선택지 도구나 확인 도구를 한 번 부른다. 값은 Control Plane 을 거치지 않는다.
     *
     * @param ownerBrowser {@link #call} 과 같다
     */
    default CallResult callWithVault(String connectorId, String tool, String vault, String ownerBrowser) {
        return callWithVault(connectorId, tool, vault, ownerBrowser, null);
    }


    /** OAuth 확인은 대기 또는 본 연결의 토큰 통로 주소를 확인 도구의 환경에 함께 넣는다. */
    CallResult callWithVault(String connectorId, String tool, String vault, String ownerBrowser, VaultAccess oauth);


    /**
     * 후보 값으로 표준 플러그인({@code schema: 3})의 MCP 서버에 붙어 {@code tools/list} 만 받는다. 도구를 부르지 않는다.
     *
     * <p>확인 도구가 없는 커넥터의 연결 확인이다(ADR-20261101 / plugin-without-assistant-json). 이 경로를 모르는 옛 대시보드 plugin 이면
     * {@code unavailable} 이다.
     */
    default ConnectorToolListing listTools(String connectorId, Map<String, String> values) {
        return ConnectorToolListing.failure(ConnectorCallError.UNAVAILABLE);
    }


    /** 보관 파일의 값으로 {@link #listTools} 와 같은 것을 받는다. 값은 Control Plane 을 거치지 않는다. */
    default ConnectorToolListing listToolsWithVault(String connectorId, String vault) {
        return ConnectorToolListing.failure(ConnectorCallError.UNAVAILABLE);
    }


    /**
     * 연결의 칸 값을 보관 파일에 쓴다. 같은 이름의 보관 파일이 있으면 바꾼다.
     *
     * @param values 칸 key 를 키로 한 값. 칸이 없는 커넥터는 빈 값이다
     */
    void putVault(String vault, String connectorId, Map<String, String> values);


    /**
     * 보관 파일을 지운다.
     *
     * @return 지운 것이 있었는가. 없었으면 거짓이다
     */
    boolean deleteVault(String vault);


    /**
     * 승인한 호출을 한 번 실행한다. 결과를 알 수 없으면 {@link ConnectorExecutionUnknown} 을 던진다.
     *
     * <p>실행되지 않은 것이 분명한 거절은 실패 결과로 돌려준다. 받은 쪽은 어느 경우에도 다시 부르지 않는다.
     *
     * @param hermesTool 실행할 도구의 등록 이름
     * @param argsJson 승인한 인자의 JSON object 글. 값이 같은 JSON 으로 다시 써서 보낸다
     */
    CallResult execute(String profile, String connectorId, String hermesTool, String argsJson);


    /** 읽기 전용 금융 준비다. 옛 구현의 미지원은 금융 차단으로 읽는다. */
    default CallResult prepare(String profile, String connectorId, String hermesTool, String argsJson) {
        return CallResult.failure(ConnectorCallError.UNAVAILABLE);
    }


    /**
     * 상품 고르기 카드 도구(선언의 {@code execution_guard.offer_tool})를 대시보드 준비 경로로 한 번 부른다. 결과는 카드 원문이다
     * (docs/features/connectors/purchase-flow/design.md 의 「PR3 상품 고르기 카드」). 옛 구현의 미지원은 카드를 만들지 않는 것으로 읽는다.
     */
    default CallResult prepareOffer(String profile, String connectorId, String hermesTool, String argsJson) {
        return CallResult.failure(ConnectorCallError.UNAVAILABLE);
    }


    /** 원문과 일회성 권한을 단 한 번 전송한다. 기존 execute로 우회하지 않는다. */
    default CallResult executeApproved(
        String profile, String connectorId, String hermesTool, ConnectorApprovedExecution execution) {
        return CallResult.failure(ConnectorCallError.UNAVAILABLE);
    }


    /**
     * 보관 파일의 값으로 그 profile 에 커넥터를 붙인다.
     *
     * <p>요청에 그 에이전트의 {@code sandboxOwner} 를 늘 싣는다. 사용자 첨부를 읽는 커넥터는 대시보드가 그 주인의 첨부 디렉터리를
     * 서버 정의에 넣는다(ADR-20261007 connector-owner-attachments). 보내기 전에 그 주인의 첨부 디렉터리를 최선 노력으로 만든다.
     * 만들지 못해도 경고만 남기고 요청을 보낸다. 첨부를 선언한 커넥터면 대시보드가 디렉터리를 확인하지 못해 409 로 거절한다.
     *
     * @param sandboxOwner 그 에이전트의 실행 공간 주인. {@code Agent#sandboxOwner()} 의 값이다
     * @param ownerBrowser 그 바인딩의 표식을 실은 브라우저 중계 주소(ADR-20261008 / browser-gateway-token). 중계가 꺼졌으면 빈 값이다.
     * null 이면 본문에 키를 싣지 않는다. 사용자 브라우저를 쓰는 커넥터에만 넘긴다
     * @throws ConnectorInstallConflict 대시보드가 409 로 답했을 때. 그 profile 의 설정과 충돌한다
     * @throws ConnectorSandboxUnavailable 대시보드가 409 {@code sandbox_unavailable} 로 답했을 때. 그 profile 에 실행 공간이 없거나
     * 첨부 디렉터리를 확인하지 못했다
     * @throws ConnectorProfileRejected 대시보드가 401 로 답했을 때. 그 profile 이 커넥터를 받지 않는다
     */
    InstallResult bindConnector(
        String profile, String connectorId, String vault, String sandboxOwner, String ownerBrowser);


    /** 비밀이 아닌 guard 맥락을 싣는다. 옛 요청의 본문과 시그니처는 유지한다. */
    default InstallResult bindConnector(
        String profile,
        String connectorId,
        String vault,
        String sandboxOwner,
        String ownerBrowser,
        JsonNode guard) {
        if (guard != null) {
            throw new IllegalStateException();
        }
        return bindConnector(profile, connectorId, vault, sandboxOwner, ownerBrowser);
    }


    /**
     * {@code cycleOff} 면 설정의 그 서버만 끄는 설치를 보낸다({@code bind.cycle: "off"}, ADR-20261120 / connector-auto-apply).
     * 거짓이면 guard 설치와 같다.
     */
    default InstallResult bindConnector(
        String profile,
        String connectorId,
        String vault,
        String sandboxOwner,
        String ownerBrowser,
        JsonNode guard,
        boolean cycleOff) {
        if (cycleOff) {
            throw new IllegalStateException();
        }
        return bindConnector(profile, connectorId, vault, sandboxOwner, ownerBrowser, guard);
    }


    /**
     * 값의 자리를 함께 보내는 설치다. {@code values} 가 null 이면 보관 파일 설치({@code bind.vault} 만)와 같다.
     */
    default InstallResult bindConnector(
        String profile,
        String connectorId,
        String vault,
        String sandboxOwner,
        String ownerBrowser,
        JsonNode guard,
        boolean cycleOff,
        BindValues values) {
        if (values != null) {
            throw new IllegalStateException();
        }
        return bindConnector(profile, connectorId, vault, sandboxOwner, ownerBrowser, guard, cycleOff);
    }


    /**
     * 그 profile 에 붙인 커넥터를 뗀다. 실행 공간 주인을 보내 대시보드가 docker 셸의 마운트도 갱신할 수 있게 한다.
     *
     * @throws ConnectorInstallConflict 대시보드가 409 로 답했을 때
     * @throws ConnectorProfileRejected 대시보드가 401 로 답했을 때
     */
    InstallResult unbindConnector(String profile, String connectorId, String sandboxOwner);


    /** 그 profile 의 설치 상태다. 대시보드의 목록에 그 커넥터가 없으면 설치되지 않은 것으로 돌려준다. */
    ConnectorState readConnector(String profile, String connectorId);


    /**
     * 그 profile 의 {@code fos-ctx} 가 사람이 없는 실행의 도구 판정을 하는 묶음인가(ADR-20261105 / event-watch). 대시보드의 판정은 profile 단위라
     * 어느 플러그인과도 맞지 않는 이름으로 읽는다. 정책 hook 도 함께 있어야 참이다. 아침 브리핑이 기본 비서와 맡을 전문 에이전트의 profile 에서 본다.
     */
    default boolean readToolGuard(String profile) {
        ConnectorState state = readConnector(profile, NO_CONNECTOR);
        return state.toolGuard() && state.policyHook();
    }


    /** 그 profile 의 설정대로 MCP 서버를 따로 띄워 도구 목록을 읽는다. 실패한 답은 까닭 분류만 갖는다. */
    ProbeResult probe(String profile, String mcpServer);


    boolean putEnv(String profile, String key, String value);


    boolean deleteEnv(String profile, String key);
}
