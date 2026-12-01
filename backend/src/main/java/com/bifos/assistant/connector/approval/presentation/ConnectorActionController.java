package com.bifos.assistant.connector.approval.presentation;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.approval.application.ConnectorFinancialSummaries;
import com.bifos.assistant.connector.approval.application.FinancialLimitChanges;
import com.bifos.assistant.connector.contentdraft.application.ContentDraftJobs;
import com.bifos.assistant.connector.contentdraft.application.ContentDraftSaveApproval;
import com.bifos.assistant.connector.action.application.ConnectorActionRoots;
import com.bifos.assistant.connector.action.domain.type.GrantPeriod;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.approval.presentation.ConnectorActionDtos.ActionView;
import com.bifos.assistant.connector.approval.presentation.ConnectorActionDtos.ApproveRequest;
import com.bifos.assistant.connector.approval.presentation.ConnectorActionDtos.ConversationGrantView;
import com.bifos.assistant.connector.approval.presentation.ConnectorActionDtos.GrantView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.ErrorResponse;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 승인 줄의 조회와 승인과 거절, 결과를 모르는 줄의 확인, 상시 허락의 조회와 거두기다(ADR-050).
 *
 * <p>누구의 줄인지는 로그인에서만 정한다. 남의 줄과 남의 허락은 없는 것과 같은 응답이고 관리자에게도 같다.
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ConnectorActionController {
    private final ConnectorActionService actions;
    private final ContentDraftSaveApproval contentDrafts;
    private final ContentDraftJobs contentDraftJobs;
    private final ConnectorFinancialSummaries financialSummaries;
    private final FinancialLimitChanges limitChanges;
    private final ConversationAccess conversations;
    private final CurrentUserProvider currentUser;
    private final ConnectorActionRoots actionRoots;


    /** 주소의 번호는 대화의 공개 식별자다. 주인의 대화가 아니면 다른 대화 경로와 같은 응답이다. */
    @GetMapping("/chat/conversations/{conversationId}/connector-actions")
    public List<ActionView> list(@PathVariable UUID conversationId) {
        CurrentUser user = currentUser.require();
        Long id = conversations.requireOwnId(user, conversationId);
        var views = actions.listForConversation(user, id);
        // 원고 저장 줄은 job 링크로 찾은 요약을 붙인다. 화면은 이 요약이 있는 줄만 원고 카드로 그린다.
        var actionIds = views.stream().map(view -> view.actionId()).toList();
        var summaries = contentDraftJobs.summaries(user, id, conversationId, actionIds);
        // 금융 줄은 저장한 snapshot 의 요약을 붙인다. 화면은 요약을 열지 못한 금융 줄에 승인 단추를 그리지 않는다.
        var financial = financialSummaries.summaries(user,
            views.stream().filter(view -> view.risk() == ToolRisk.FINANCIAL).map(view -> view.actionId()).toList());
        // 주문 상한 변경 줄은 요청한 값과 지금 최대치를 붙인다.
        var limitChange = limitChanges.summaries(user,
            views.stream().filter(view -> FinancialLimitChanges.TOOL.equals(view.toolName())).map(view -> view.actionId()).toList());
        // 위임 자식처럼 대화의 에이전트와 다른 에이전트가 요청한 줄은 그 이름표를 붙인다.
        var requesters = actions.requestersOf(user, id, actionIds);
        // 주문서 준비 줄(PURCHASE)은 저장한 snapshot 의 주문서 요약을 붙인다(ADR-20261113 / purchase-checkout).
        var checkouts = financialSummaries.checkouts(user,
            views.stream().filter(view -> view.risk() == ToolRisk.PURCHASE).map(view -> view.actionId()).toList());
        var displays = financialSummaries.displays(user, List.copyOf(financial.keySet()));
        // 브라우저 카드와 상태 줄이 그 줄을 띄운 답을 찾게 실행 트리의 루트 번호를 붙인다.
        var roots = actionRoots.ofActions(user, id, actionIds);
        return views.stream()
            .map(view -> ActionView.from(view, summaries.get(view.actionId()), financial.get(view.actionId()),
                limitChange.get(view.actionId()), requesters.get(view.actionId())).withCheckout(checkouts.get(view.actionId()))
                .withDisplay(displays.get(view.actionId())).withRoot(roots.get(view.actionId())))
            .toList();
    }


    /** 본문이 없으면 상시 허락도 대화 허락도 주지 않는 승인이다. */
    @PostMapping("/connector-actions/{actionId}/approve")
    public ActionView approve(@PathVariable UUID actionId, @RequestBody(required = false) ApproveRequest request) {
        CurrentUser user = currentUser.require();
        GrantPeriod grant = request == null ? null : request.grant();
        boolean conversationGrant = request != null && Boolean.TRUE.equals(request.conversationGrant());
        // 원고 snapshot 에 연결된 줄은 job 링크로 골라 원고 저장 승인으로 넘긴다. 인자 글이나 도구 이름으로 고르지 않는다.
        if (contentDrafts.select(user, actionId).isPresent()) {
            var approved = contentDrafts.approve(user, actionId, grant, conversationGrant);
            // 화면이 응답으로 자기 줄을 바꾸므로 원고 줄은 목록과 같은 요약을 붙여 돌려준다.
            return ActionView.from(approved, contentDraftJobs.summaryOf(user, actionId).orElse(null));
        }
        var approved = actions.approve(user, actionId, grant, conversationGrant);
        return ActionView.from(approved, null, financialSummaries.summaryOf(user, actionId).orElse(null),
            limitChanges.summaryOf(user, actionId).orElse(null)).withCheckout(financialSummaries.checkoutOf(user, actionId).orElse(null))
            .withDisplay(financialSummaries.displays(user, List.of(actionId)).get(actionId));
    }


    /** 그 대화에서 계속 허용 중인 도구다. 주인의 대화가 아니면 다른 대화 경로와 같은 응답이다. */
    @GetMapping("/chat/conversations/{conversationId}/connector-conversation-grants")
    public List<ConversationGrantView> conversationGrants(@PathVariable UUID conversationId) {
        CurrentUser user = currentUser.require();
        return actions.conversationGrants(user, conversations.requireOwnId(user, conversationId)).stream()
            .map(ConversationGrantView::from)
            .toList();
    }


    @DeleteMapping("/chat/conversations/{conversationId}/connector-conversation-grants/{grantId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeConversationGrant(@PathVariable UUID conversationId, @PathVariable Long grantId) {
        CurrentUser user = currentUser.require();
        actions.revokeConversationGrant(user, conversations.requireOwnId(user, conversationId), grantId);
    }


    @PostMapping("/connector-actions/{actionId}/reject")
    public ActionView reject(@PathVariable UUID actionId) {
        CurrentUser user = currentUser.require();
        var rejected = actions.reject(user, actionId);
        return ActionView.from(rejected, contentDraftJobs.summaryOf(user, actionId).orElse(null),
            financialSummaries.summaryOf(user, actionId).orElse(null), limitChanges.summaryOf(user, actionId).orElse(null))
            .withCheckout(financialSummaries.checkoutOf(user, actionId).orElse(null))
            .withDisplay(financialSummaries.displays(user, List.of(actionId)).get(actionId));
    }


    /** 결과를 모르는 줄을 확인했다고 적는다. 거절과 같은 응답이다. */
    @PostMapping("/connector-actions/{actionId}/acknowledge")
    public ActionView acknowledge(@PathVariable UUID actionId) {
        CurrentUser user = currentUser.require();
        var acknowledged = actions.acknowledge(user, actionId);
        return ActionView.from(acknowledged, contentDraftJobs.summaryOf(user, actionId).orElse(null),
            financialSummaries.summaryOf(user, actionId).orElse(null), limitChanges.summaryOf(user, actionId).orElse(null))
            .withCheckout(financialSummaries.checkoutOf(user, actionId).orElse(null))
            .withDisplay(financialSummaries.displays(user, List.of(actionId)).get(actionId));
    }


    @GetMapping("/connector-grants")
    public List<GrantView> grants() {
        return actions.grants(currentUser.require()).stream()
            .map(GrantView::from)
            .toList();
    }


    @DeleteMapping("/connector-grants/{grantId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeGrant(@PathVariable Long grantId) {
        actions.revokeGrant(currentUser.require(), grantId);
    }


    /** {@code grant} 가 모르는 글이면 입력 오류다. 다른 입력 오류와 같은 모양으로 답한다. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> unreadableRequest() {
        return ResponseEntity.badRequest()
            .body(new ErrorResponse(ErrorCode.VALIDATION_FAILED.name(), "invalid connector action request"));
    }
}
