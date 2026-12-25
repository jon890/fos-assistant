package com.bifos.assistant.mcp.tool.report.application;

import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpToolDeclaration;
import com.bifos.assistant.orchestration.application.WorkViews;
import com.bifos.assistant.orchestration.application.dto.ReportOutcome;
import com.bifos.assistant.orchestration.domain.SubtaskReport;
import com.bifos.assistant.orchestration.domain.SubtaskReportRules;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 맡은 에이전트가 일을 끝내거나 멈추기 직전에 남기는 결과 보고 도구 {@code agent_report} 다(docs/features/agent/multi-task-card/design.md 의
 * 「맡은 에이전트의 결과 보고(PR2)」). 인자와 결과는 실행 기록에 남지 않는다({@code WithheldToolContent}).
 *
 * <p>하위 작업 자신의 실행만 보고한다. Hermes 내장 하위 에이전트는 자기 session 이 하위 작업 실행에 묶여 같은 실행으로 풀리므로, 루트 session 에서 부른
 * 호출만 받아 보고를 덮지 못하게 한다(spec DECISION55).
 */
@Service
@RequiredArgsConstructor
public class McpReportTool {

    public static final String NAME = "agent_report";

    private static final String DESCRIPTION = "다른 에이전트가 맡긴 일을 하는 중일 때만 부른다. 일을 끝내기 직전과, 승인, 질문, 로그인으로 멈추기 직전에 한 번 불러 "
        + "결과 한 줄과 바꾼 칸을 남긴다. 새 보고가 앞 보고를 바꾼다. summary 는 결과 한 줄이다. 찾아보기와 정리도 최종 보고에는 summary 와 achieved 를 넣는다. "
        + "맡은 목표를 이루면 achieved 를 true, 등록하지 못한 채 끝나는 등 목표를 이루지 못하면 false 로 둔다. 조회와 비교가 목표인 일에서는 확인한 사실과 근거를 결과로 내고 확인하지 못한 항목을 분명하게 밝히면 조사를 마친 것이다. 확인할 자료가 전혀 없거나 조회 자체가 막혔으면 false 로 둔다. 다만 조회가 목표이고 읽은 스킬이 확인하지 못했다는 답도 끝난 답으로 정했으면 true 로 둔다. 신청, 등록, 구매 등 실제로 해야 할 동작을 하지 못했을 때도 false 로 둔다. "
        + "사용자가 정할 일이면 먼저 ask_user 로 묻는다. false 면 summary 를 " + SubtaskReportRules.UNACHIEVED_SUMMARY_MAX_CHARS
        + "자 안으로 쓰고, 맨 앞에 사용자가 답하면 이어 갈 수 있는 질문을 적고, 답해도 할 수 없을 때만 다른 방법으로 해도 같다고 적는다. 까닭은 그 뒤에 적는다. 진행 중이나 사람을 기다릴 때는 생략한다. "
        + "site_blocked 는 브라우저 도구로 열었을 때 사이트가 막아(site_refused 포함) 목표를 이루지 못하고 멈출 때만 true 로 둔다. 접근 거부나 사용 권한 없음 화면, 비정상 접근 안내, 자동 접근 차단, 사람에게 넘기지 못한 보안문자가 여기 든다. "
        + "web_extract 처럼 서버가 페이지를 직접 읽는 도구만 403 등으로 막힌 것은 들지 않는다. 브라우저 도구를 쓸 수 있으면 그것으로 열어 본다. "
        + "로그인이 필요함, 품절, 화면이나 주소를 찾지 못함, 잠깐의 오류나 시간 초과는 아니다. true 면 서버가 이 일을 다시 시키지 않는다. "
        + "connection_not_needed 는 이번 일에서 도구가 연결이 필요하다며 멈췄지만 그 연결 없이도 맡은 일을 이어 가거나 끝낼 수 있을 때만 true 로 둔다. true 면 서버가 그 연결 카드를 닫고 연결을 기다리지 않는다. agent_delegate 로 맡은 일이면 보고는 저장하지 않고 그 일에서 뜬 연결 카드만 닫는다. "
        + "연결이 하나라도 있어야 맡은 일을 할 수 있으면 비운다. 비우면 사용자가 연결할 때까지 기다린다. "
        + "fields 는 칸마다 name, before, after 와 state(applied 반영함, waiting 기다림, not_yet 아직)이고, 기다림이면 wait_label 에 짧은 알약 글을 둔다. "
        + "비밀값이나 개인 식별 값(이메일, 전화번호, 주소, 계좌)이 든 칸은 sensitive 를 true 로 두고 before, after 를 비운다. "
        + "kind 는 일 종류로 profile, resume, shopping, ledger, schedule, research 가운데 고르고 모르면 비운다. "
        + "next_action 은 사람이 이어서 할 단추(label, url), view 는 결과를 보러 갈 사이트(site, url)이고 url 은 https 만 쓴다. "
        + "칸이 차례로 하는 단계면 steps 를 true 로 두고, 일을 시작할 때 모든 칸을 not_yet 으로 한 번 남기고 단계가 끝날 때마다 다시 남긴다. "
        + "단계 칸에는 stage 로 단계 종류(find 찾기와 비교, pick 후보 고르기, options 옵션과 수량, seller 판매처, checkout 주문서까지, "
        + "review 배송지와 결제 수단 확인, approve 최종 결제 승인, result 결제와 주문 확인)를 둘 수 있고 맞는 종류가 없으면 비운다. "
        + "단계 이름과 순서는 작업 지식을 따른다. 구매 추천의 summary 와 결과 글은 비교한 후보의 구성과 결제 예상액, 낱개 가격, 적립과 실 체감가, 추천과 근거, 사람이 할 다음 행동을 적는다. "
        + "선택이나 주문 전이라는 정상 대기 상태는 state 에 기록하며 결과 글에서 되풀이하지 않는다. 실제 오류나 취소·결제 결과는 확인한 사실을 알린다. 결과 글은 따로 답으로 돌려준다.";

    private final WorkViews works;


    /** 보고를 저장하고 결과를 돌려준다. */
    public Map<String, Object> report(McpCaller caller, SubtaskReport raw, boolean connectionNotNeeded) {
        ReportOutcome outcome = Objects.equals(caller.context().sessionId(), caller.context().rootSessionId())
            ? works.recordReport(caller.user().id(), caller.executionId(), raw, connectionNotNeeded)
            : ReportOutcome.notSubtask();
        return switch (outcome.kind()) {
            case SAVED -> McpToolService.success("{\"saved\":true}");
            case CONNECTION_CLOSED -> McpToolService.success("{\"saved\":false,\"note\":\"필요 없는 연결 카드를 닫았다. 결과는 답 글로 돌려준다\"}");
            case NOT_SUBTASK -> failure("NOT_ALLOWED", outcome.message(), "결과는 답 글로 돌려준다");
            case INVALID -> failure("INVALID_REPORT", outcome.message(), "고쳐서 agent_report 를 다시 부른다");
        };
    }


    private static Map<String, Object> failure(String code, String message, String next) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("message", message);
        return McpToolService.jsonFailure(body, ToolFailureText.alternative(message, next));
    }


    /** 도구 정의다. {@code kind} 와 {@code stage} 는 모르는 값을 비우도록 스키마의 값 목록에 두지 않고 설명에만 적는다(spec DECISION39). */
    public static McpToolDeclaration declaration() {
        Map<String, Object> link = Map.of(
            "type", "object",
            "additionalProperties", false,
            "properties", Map.of("label", Map.of("type", "string"), "url", Map.of("type", "string")),
            "required", List.of("label", "url"));
        Map<String, Object> field = Map.of(
            "type", "object",
            "additionalProperties", false,
            "properties", Map.of(
                "name", Map.of("type", "string"),
                "before", Map.of("type", "string"),
                "after", Map.of("type", "string"),
                "state", Map.of("type", "string", "enum", SubtaskReport.STATES),
                "wait_label", Map.of("type", "string"),
                "sensitive", Map.of("type", "boolean"),
                "stage", Map.of("type", "string")),
            "required", List.of("name", "state"));
        return new McpToolDeclaration(
            NAME, "Report whether delegated work achieved its goal, the summary and changed fields.",
            DESCRIPTION,
            Map.of(
                "type", "object",
                "additionalProperties", false,
                "properties", Map.of(
                    "kind", Map.of("type", "string"),
                    "basis", Map.of("type", "string"),
                    "achieved", Map.of("type", "boolean"),
                    "site_blocked", Map.of("type", "boolean"),
                    "connection_not_needed", Map.of("type", "boolean"),
                    "summary", Map.of("type", "string", "minLength", 1),
                    "fields", Map.of("type", "array", "items", field),
                    "next_action", link,
                    "view", Map.of(
                        "type", "object",
                        "additionalProperties", false,
                        "properties", Map.of("site", Map.of("type", "string"), "url", Map.of("type", "string")),
                        "required", List.of("site", "url")),
                    "steps", Map.of("type", "boolean")),
                "required", List.of("summary")));
    }
}
