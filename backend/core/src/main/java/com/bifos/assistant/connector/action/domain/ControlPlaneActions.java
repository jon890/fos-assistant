package com.bifos.assistant.connector.action.domain;

import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.connection.domain.ToolPolicy;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 플러그인 도구가 아니라 Control Plane 이 하는 동작의 승인 줄이다(docs/features/connectors/connector-policy/flow.md).
 *
 * <p>같은 {@code connector_action} 표와 카드 흐름을 쓰되, 커넥터 연결 없이 만들고 카탈로그 대신 여기의 정책으로 그린다. 상시 허락과
 * 대화 허락이 없고, 승인 뒤 결과는 다음 turn 이 아니라 알림 줄로만 남긴다. 예외는 범용 「내 브라우저」 의 승인 카드
 * ({@link #BROWSER_APPROVAL_TOOLS})다. 이어 가는 줄({@link #continues})은 사람이 연 흐름이고 깨우기가 켜져 있으면 자동 turn 으로 결과를 전한다
 * (docs/features/browser/profile-browser-sync/design.md 의 「두 번째 PR 승인한 카드로 이어 가기」). 탭 열기·닫기, 기억 지우기, 예약 작업
 * 지우기, 연결 붙이기는 카드 없이 하지만, 지난 줄이 카드로 보이도록 정책과 제목을 남긴다(ADR-20261203 / money-only-approval).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ControlPlaneActions {
    /** 승인 줄의 {@code connector_id} 다. Control Plane MCP 서버 이름과 같고 카탈로그에 없다. */
    public static final String CONNECTOR_ID = "fos-assistant";
    /** 예약 작업 지우기다. MCP 도구 이름과 같다. 지금은 카드 없이 지우고, 지난 줄이 카드로 보이도록 정책만 남긴다. */
    public static final String TASK_DELETE = "task_delete";
    /** 기억 지우기다. MCP 도구 이름과 같다. 지금은 카드 없이 지우고, 지난 줄이 카드로 보이도록 정책만 남긴다. */
    public static final String MEMORY_FORGET = "memory_forget";
    /** 연결을 새 전문 에이전트를 만들어 붙이기다. MCP 도구 이름과 같다. 지금은 카드 없이 붙이고, 지난 줄이 카드로 보이도록 정책만 남긴다. */
    public static final String CONNECTOR_ATTACH = "connector_attach";
    /** 「내 브라우저」 탭 닫기다. MCP 도구 이름과 같다(docs/features/browser/agent-browser/design.md). */
    public static final String BROWSER_TAB_CLOSE = "browser_tab_close";
    /** 「내 브라우저」 탭 열기다. MCP 도구 이름과 같다. */
    public static final String BROWSER_TAB_OPEN = "browser_tab_open";
    /** 「내 브라우저」 한 화면의 누르기와 글자 넣기 묶음이다. MCP 도구 이름과 같다(docs/features/browser/agent-browser/design.md 의 「PR3 화면 묶음 조작」). */
    public static final String BROWSER_PAGE_ACT = "browser_page_act";
    /**
     * 에이전트 브라우저 도구가 만난 로그인 화면의 넘기기다. 승인 카드가 아니라 통과한 줄에 {@code LOGIN} 넘기기만 적는다(docs/features/browser/in-chat-login/design.md
     * 의 「PR1 에이전트 도구의 로그인 신호」). MCP 도구 이름이 아니다.
     */
    public static final String BROWSER_LOGIN = "browser_login";
    /**
     * 대화에서 부탁한 사이트 연결의 로그인 넘기기다. MCP 도구 이름과 같다. {@link #BROWSER_LOGIN} 처럼 통과한 줄에 {@code LOGIN} 넘기기만 적고, 인자
     * {@code site}, {@code then} 으로 연결 끝의 알림을 정한다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 연결 도구」).
     */
    public static final String SERVICE_CONNECT = "service_connect";
    /**
     * 비서가 읽은 간편인증 화면의 넘기기다. 통과한 줄에 {@code SIMPLE_AUTH} 넘기기만 적고, 판정한 화면 요소를 암호문 인자 칸에 둔다
     * (docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」). MCP 도구 이름이 아니다.
     */
    public static final String BROWSER_SIMPLE_AUTH = "browser_simple_auth";
    /**
     * 사람이 「직접 할게요」 로 가져가 멈춘 비서 일의 넘기기다. 통과한 줄에 {@code HUMAN_BROWSER} 넘기기만 적는다(docs/features/browser/browser-lock/design.md
     * 의 「가져오기와 멈춤」). MCP 도구 이름이 아니다.
     */
    public static final String BROWSER_TAKEN = "browser_taken";
    /** 승인한 결과를 자동 turn 으로 이어 가는 범용 「내 브라우저」 승인 카드의 도구다. 새 브라우저 승인 카드는 여기에 더한다. */
    public static final Set<String> BROWSER_APPROVAL_TOOLS = Set.of(BROWSER_PAGE_ACT);
    /** 이어 가는 상태다. 승인해 실행한 결과이고, 거절과 만료는 알림 줄만 남긴다. */
    private static final Set<ActionStatus> CONTINUED = Set.of(ActionStatus.SUCCEEDED, ActionStatus.FAILED, ActionStatus.UNKNOWN);
    /** 사람이 브라우저를 쥐었거나 「직접 할게요」 로 가져간 결과의 오류 코드다. 사람이 하고 있으므로 이어 가지 않는다. */
    private static final Set<String> TAKEN = Set.of("human_held", "taken_over");
    /** 화면 조작 카드의 실행 칸이다. 탭 번호, 승인 때의 승인 지문, 단계 목록(JSON), 사람에게 넘길 단추가 있는지다. 카드에는 보이지 않는다. */
    public static final Set<String> BROWSER_ACT_FIELDS = Set.of("tab_id", "screen", "plan", "stop_at");
    /** 닫기 카드의 실행 칸이다. {@code <탭 번호>:<주소 지문>} 을 쉼표로 이은 글이고 카드에는 보이지 않는다. */
    public static final String BROWSER_TARGETS = "targets";
    /** 넘기기 카드와 알림이 플러그인 이름 대신 보일 이름이다. */
    public static final String TITLE = "에이전트의 브라우저 조작";
    /** 등록 이름의 앞붙임이다. Hermes 는 이 이름을 쓰지 않는다. */
    private static final String HERMES_PREFIX = "fos_";

    /** 승인 줄의 판정이다. 늘 승인을 받는 쓰기라 상시 허락과 대화 허락이 없다. */
    public static final ToolPolicyDecision DECISION = new ToolPolicyDecision(ActionDecision.NEEDS_APPROVAL, null, ToolRisk.WRITE, ToolApproval.ALWAYS);

    private static final Map<String, ToolPolicy> POLICIES = Map.of(
        BROWSER_TAB_CLOSE, new ToolPolicy(ToolRisk.WRITE, ToolApproval.ALWAYS, "브라우저 탭 닫기", false, Set.of()),
        BROWSER_TAB_OPEN, new ToolPolicy(ToolRisk.WRITE, ToolApproval.ALWAYS, "브라우저 탭 열기", false, Set.of()),
        BROWSER_PAGE_ACT, new ToolPolicy(ToolRisk.WRITE, ToolApproval.ALWAYS, "브라우저 화면 조작", false, Set.of()),
        BROWSER_LOGIN, new ToolPolicy(ToolRisk.READ, ToolApproval.NONE, "브라우저 로그인", false, Set.of()),
        SERVICE_CONNECT, new ToolPolicy(ToolRisk.READ, ToolApproval.NONE, "서비스 연결", false, Set.of()),
        BROWSER_SIMPLE_AUTH, new ToolPolicy(ToolRisk.READ, ToolApproval.NONE, "브라우저 간편인증", false, Set.of()),
        BROWSER_TAKEN, new ToolPolicy(ToolRisk.READ, ToolApproval.NONE, "사람이 쓰는 브라우저", false, Set.of()),
        TASK_DELETE, new ToolPolicy(ToolRisk.WRITE, ToolApproval.ALWAYS, "예약 작업 지우기", false, Set.of("task_id", "task", "next_run")),
        MEMORY_FORGET, new ToolPolicy(ToolRisk.WRITE, ToolApproval.ALWAYS, "기억 지우기", false, Set.of("memory_id", "revision")),
        CONNECTOR_ATTACH,
        new ToolPolicy(ToolRisk.WRITE, ToolApproval.ALWAYS, "새 전문 에이전트를 만들어 붙이기", false, Set.of("connector_id", "agent_name")));

    private static final Map<String, String> SCREENS = Map.of(
        BROWSER_TAB_CLOSE, "내 브라우저 화면", BROWSER_TAB_OPEN, "내 브라우저 화면", BROWSER_PAGE_ACT, "내 브라우저 화면",
        BROWSER_LOGIN, "내 브라우저 화면", SERVICE_CONNECT, "내 브라우저 화면", BROWSER_TAKEN, "내 브라우저 화면",
        BROWSER_SIMPLE_AUTH, "내 브라우저 화면",
        TASK_DELETE, "예약 작업 화면", MEMORY_FORGET, "기억 화면", CONNECTOR_ATTACH, "외부 서비스 연결 화면");

    /** 카드에 보이지 않는 실행 칸이다. 서버가 만든 값이라 사람에게 뜻이 없다(docs/features/browser/agent-browser/design.md 의 「PR1 도구」). */
    private static final Map<String, Set<String>> CARD_HIDDEN = Map.of(BROWSER_TAB_CLOSE, Set.of(BROWSER_TARGETS),
        BROWSER_PAGE_ACT, BROWSER_ACT_FIELDS, SERVICE_CONNECT, Set.of("site", "then"));

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Map<String, Map<String, String>> LABELS = Map.of(
        BROWSER_TAB_CLOSE, Map.of("tabs", "닫을 탭"),
        BROWSER_TAB_OPEN, Map.of("url", "열 주소"),
        BROWSER_PAGE_ACT, Map.of("page", "화면", "steps", "할 조작", "stop", "멈출 곳"),
        TASK_DELETE, Map.of("task", "작업", "next_run", "다음 실행", "task_id", "작업 번호"),
        MEMORY_FORGET, Map.of("memory", "기억", "content", "내용", "scope", "범위", "memory_id", "기억 번호", "revision", "버전"),
        CONNECTOR_ATTACH,
        Map.of("connector", "서비스", "agent", "만들 에이전트", "tools", "쓸 수 있게 되는 도구", "caution", "주의", "connector_id", "서비스 번호",
            "agent_name", "에이전트 이름"));


    /** 그 동작의 결과를 사용자가 확인할 화면의 이름이다. 결과를 적지 못한 줄의 알림 줄이 쓴다. */
    public static String screen(String toolName) {
        return toolName == null ? "그 화면" : SCREENS.getOrDefault(toolName, "그 화면");
    }


    /** 그 동작의 등록 이름이다. */
    public static String hermesTool(String toolName) {
        return HERMES_PREFIX + toolName;
    }


    /** 그 줄이 Control Plane 승인 줄인가. 연결 번호, 도구 이름, 등록 이름이 모두 맞아야 한다. */
    public static boolean owns(ConnectorAction action) {
        return CONNECTOR_ID.equals(action.connectorId())
            && action.toolName() != null
            && POLICIES.containsKey(action.toolName())
            && hermesTool(action.toolName()).equals(action.hermesTool());
    }


    /**
     * 줄만 보고 정하는, 결과를 자동 turn 으로 이어 갈 수 있는 줄인가. Control Plane 줄이고 {@link #BROWSER_APPROVAL_TOOLS} 의 도구이며, 승인해
     * 실행했고, 사람 몫 단추 앞에서 넘기지 않았고, 사람이 쥐거나 가져가지 않았다. 실행 트리와 깨우기 설정은 부르는 쪽이 함께 본다.
     */
    public static boolean continues(ConnectorAction action) {
        return owns(action)
            && BROWSER_APPROVAL_TOOLS.contains(action.toolName())
            && CONTINUED.contains(action.status())
            && action.handoff() == null
            && (action.errorCode() == null || !TAKEN.contains(action.errorCode()));
    }


    /** 그 동작의 카드 정책이다. 모르는 이름이면 빈 값이다. */
    public static Optional<ToolPolicy> policy(String toolName) {
        return Optional.ofNullable(toolName == null ? null : POLICIES.get(toolName));
    }


    /** 카드가 인자 이름 대신 보일 글이다. */
    public static Map<String, String> labels(String toolName) {
        return toolName == null ? Map.of() : LABELS.getOrDefault(toolName, Map.of());
    }


    /**
     * 카드에 보일 인자다. 그 동작의 실행 칸을 뺀다. 읽지 못하는 인자는 그대로 돌려줘 카드 가림이 통째로 가리게 둔다.
     *
     * @param argsJson 승인 줄의 인자. 문자열 칸의 JSON 객체다
     */
    public static String cardArgs(String toolName, String argsJson) {
        Set<String> hidden = toolName == null ? Set.of() : CARD_HIDDEN.getOrDefault(toolName, Set.of());
        if (hidden.isEmpty() || argsJson == null) {
            return argsJson;
        }
        try {
            Map<String, Object> args = JSON.readValue(argsJson, new TypeReference<LinkedHashMap<String, Object>>() {
            });
            args.keySet().removeAll(hidden);
            return JSON.writeValueAsString(args);
        } catch (JacksonException ex) {
            return argsJson;
        }
    }
}
