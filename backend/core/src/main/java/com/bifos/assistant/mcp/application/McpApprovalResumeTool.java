package com.bifos.assistant.mcp.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpToolDeclaration;
import com.bifos.assistant.mcp.application.port.AnsweredStuckCards;
import com.bifos.assistant.mcp.application.port.ApprovalResumes;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.domain.McpToolRule;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 에이전트가 사람 화면에서 멈춘 승인한 작업을 같은 승인으로 이어 가는 MCP 도구다(docs/features/browser/browser-cowork/spec.md 의 REQ8, REQ9).
 *
 * <p>이어 갈 승인은 호출한 실행의 대화에서만 고르고, 하위 작업 실행이면 같은 하위 작업의 승인만 고른다. 결과는 늘 오류가 아닌 글이다. Hermes 는 같은 서버의 오류 결과가 연속
 * 3회면 그 서버를 잠시 막으므로, 이어 갈 승인이 없다는 답이 이 서버의 다른 도구를 막지 않게 한다.
 */
@Service
@RequiredArgsConstructor
public class McpApprovalResumeTool {
    public static final String NAME = McpToolName.APPROVAL_RESUME.wire();
    /** 비서가 멈춘 단계를 적는 한 줄의 글자 수 상한이다. */
    public static final int MAX_STUCK = 200;
    private final ApprovalResumes resumes;
    private final BrowserToolAccess access;
    private final AnsweredStuckCards answered;


    public Map<String, Object> resume(McpCaller caller) {
        return resume(caller, null, false);
    }


    public Map<String, Object> resume(McpCaller caller, String stuck, boolean end) {
        return resume(caller, stuck, end, null);
    }


    public Map<String, Object> resume(McpCaller caller, String stuck, boolean end, UUID offer) {
        if (stuck == null && !end) {
            // 이어 가는 실행은 브라우저를 쓴다. 승인 열쇠가 아니라 부른 일의 열쇠로 차례를 청해, 그 일이 쥔 채로 실행한다
            // (docs/features/browser/browser-lock/design.md 의 「승인한 실행의 줄 서기」). 사용자가 멈춤 카드 대신 대화로 답했으면 그 카드를 먼저 닫아
            // 그 카드의 사람 차지가 차례를 막지 않게 한다
            answered.close(caller.originExecution());
            Optional<Map<String, Object>> refused = access.turn(caller);
            if (refused.isPresent()) {
                return refused.get();
            }
        }
        return McpToolService.success(resumes.resume(caller.user(), caller.originExecution(), stuck, end, offer));
    }


    public Map<String, Object> suggestPurchase(McpCaller caller, UUID offer, String pointsMode, UUID card) {
        return McpToolService.success(resumes.suggestPurchase(caller.user(), caller.originExecution(), offer, pointsMode, card));
    }


    public McpToolDeclaration declaration() {
        var schema = new LinkedHashMap<String, Object>(Map.of("type", "object", "additionalProperties", false, "properties",
            Map.of("stuck", Map.of("type", "string", "minLength", 1, "maxLength", MAX_STUCK), "end", Map.of("type", "boolean"),
                "offer", Map.of("type", "string", "format", "uuid"),
                "pointsMode", Map.of("type", "string", "enum", List.of("ALL", "NONE")),
                "cardId", Map.of("type", "string", "format", "uuid")),
            "required", List.of()));
        return new McpToolDeclaration(NAME, "Resume an approved task that stopped, using the same approval.",
            "승인한 주문서 채우기처럼 사용자가 승인한 작업이 멈췄을 때 새 승인 없이 같은 승인으로 멈춘 단계부터 한 번 이어 간다. 로그인 같은 사람이 해야 "
                + "하는 화면에서 멈췄으면 그 멈춤을 알린 뒤 사용자가 이 대화에 메시지를 보냈을 때만 부른다. 승인한 주문서 채우기가 탭을 넘겼으면 그 탭에서 "
                + "주문서에 닿은 뒤 부른다. 주문서에 닿지 못하면 stuck 에 멈춘 단계를 한 줄로 적어 부르고, 그러면 사용자에게 그 탭을 넘긴다. "
                + "사용자가 다른 판매처로 하자고 하는 등 이 승인을 그만두면 end 를 참으로 부른다. "
                + "판매처 단추로 승인한 구매는 offer 에 상품 고르기 카드 번호를 넣어 시작하거나 이어 간다. "
                + "최종 구매 승인 카드의 기본 포인트 또는 등록 카드를 사용자가 바꿔 달라고 하면 offer 와 pointsMode 또는 cardId 를 넣는다. "
                + "카드 번호는 시스템이 돌려준 목록에서만 고른다. 결제는 사용자가 최종 카드에서 승인할 때만 시작한다.",
            schema,
            McpToolRule.NOT_IN_CHECK);
    }
}
