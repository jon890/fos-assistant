package com.bifos.assistant.connector.connection.application.dto;

import com.bifos.assistant.hermes.domain.ConnectorTransport;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 시작 트랜잭션이 커밋한 설치 입력이다. 엔티티와 lazy 참조, 가변 JSON을 외부 호출로 넘기지 않는다.
 *
 * <p>시도 UUID는 DB 결과 대조용이며 Hermes에 보내지 않는다.
 *
 * @param undeclaredAsk 선언하지 않은 도구를 호출마다 묻는 커넥터({@code default_tool_policy: ask})인가. 참이면 선언하지 않은 도구 수를 세지 않는다
 * @param automatic 사람이 아닌 예약 작업이 시작한 시도인가. 자동 시도의 실패는 바인딩에 실패 표시를 남긴다(ADR-20261204 / connector-apply)
 * @param resumedFailure 자동 반영이 실패한 바인딩을 다시 이은 시도인가. 이 시도도 실패하면 실패 표시를 다시 남겨 사용자 화면이 실패를
 * 계속 보이고, 자동 시도가 성공하면 앞선 대기와 알림 기록을 비운다
 * @param cycleStep 껐다 켜기의 걸음
 * @param transport 카탈로그가 알려 준 MCP 서버의 방식. 옛 대시보드거나 카탈로그에서 빠졌으면 null
 * @param sealed 연결 값을 요청 본문으로 보내는 연결인가(암호문이 있고 보관 파일을 다 옮겼다). 참이고 방식을 알면 보관 파일 대신 값의 자리를 보낸다
 * (docs/features/platform/user-secret-store/design.md 의 「Control Plane 이 부르는 경로」)
 * @param relayed 칸 있는 원격 플러그인이고 연결에 마지막 목록({@code relay_tools})이 있는가. 참이고 암호문이 있으면 값 대신 Control Plane 중계
 * 주소로 설치한다(같은 설계의 「PR3 원격 중계」). 목록이 없는 옛 원격 연결은 연결 확인이나 다시 등록이 목록을 쓸 때까지 지금처럼 사본으로 설치한다. 값 없는
 * 요청을 거절하는 원격 서버면 중계가 답할 목록이 없어 도구가 끊기기 때문이다
 * @param checkAfterReplace 값 교체 재설치가 바뀐 것 없는 답을 받으면 그 자리에서 반영을 확인해도 되는가. 시작할 때 바인딩에 재시작 대기,
 * 아직 오지 않은 반영 예정, 껐다 켜기 단계가 없었을 때만 참이다. 남은 대기를 확인 결과가 지우지 않게 한다
 */
public record ConnectorBindingAttempt(
    Long bindingId,
    Long agentId,
    Long ownerId,
    Long connectionId,
    Instant connectionRevision,
    ConnectionStatus connectionStatus,
    boolean vaultStored,
    UUID attemptId,
    Instant startedAt,
    String profile,
    String apiBaseUrl,
    CredentialScope credentialScope,
    String sandboxOwner,
    String connectorId,
    String guardProtocol,
    String guardManifestSha256,
    String vault,
    String mcpServer,
    boolean restartRequired,
    boolean checkInstallation,
    boolean replaceValues,
    ResyncOutcome waiting,
    List<String> declaredTools,
    boolean undeclaredAsk,
    boolean automatic,
    boolean resumedFailure,
    CycleStep cycleStep,
    ConnectorTransport transport,
    boolean sealed,
    boolean relayed,
    boolean checkAfterReplace) {

    public ConnectorBindingAttempt {
        declaredTools = List.copyOf(declaredTools);
    }


    /** 비밀 칸과 브라우저 중계 표식을 문자열 표현에 싣지 않는다. */
    @Override
    public String toString() {
        return "ConnectorBindingAttempt[bindingId=" + bindingId + ", attemptId=" + attemptId + "]";
    }
}
