package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.chat.conversation.domain.RoomResult;
import com.bifos.assistant.chat.nextturn.application.dto.CheckSpotAnswer;
import com.bifos.assistant.chat.nextturn.application.port.CheckSpotAnswers;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.SuggestedItem;
import com.bifos.assistant.proactive.check.application.dto.CheckResultBlock;
import com.bifos.assistant.proactive.check.application.dto.CheckResultMaterial;
import com.bifos.assistant.proactive.check.application.dto.JudgedFinding;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.FindingKind;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 승인 뒤 점검 자리에서 이어진 살펴보기의 답을 결과 메시지로 만든다(check-result-message 설계 「승인 뒤 이어진 답(PR2)」).
 *
 * <p>답에 결과 블록이 있으면 처음 살펴보기와 같이 판정해 {@code CHECK} 결과 메시지를 만든다. 블록의 제안은 같은 길로 저장한 뒤 줄을 만든다(스펙 DECISION30). 다섯 칸이 모두 비면 요약만
 * {@code CHECK_ANSWER} 로 남기고, 요약도 없으면 남기지 않는다. 보고는 새로 만들지 않는다.
 *
 * <p>블록이 없거나, 그 자리의 살펴보기 줄을 찾지 못하면 블록 앞의 답 글을 자세히 보기에 둔 {@code CHECK_ANSWER} 다(스펙 DECISION29). 그 글이
 * 비면 남기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class CheckSpotAnswerResults implements CheckSpotAnswers {

    private final ProactiveCheckRepository checks;
    private final CheckResultParser parser;
    private final CheckAnswerRenderer renderer;
    private final FollowUpService followUps;
    private final CheckResultMessages resultMessages;


    @Override
    public Optional<RoomResult> resultOf(CheckSpotAnswer answer) {
        Optional<ProactiveCheck> check = checks.findFirstByConversationIdOrderByIdDesc(answer.conversationId());
        CheckResultBlock block = parser.read(answer.text()).block();
        if (block == null || check.isEmpty()) {
            return plainAnswer(answer, check.map(ProactiveCheck::agentId).orElse(answer.agentId()));
        }
        CheckResultMaterial material = material(block);
        saveSuggestions(answer.rootExecutionId(), block);
        return resultMessages.message(
            check.get().agentId(), answer.conversationId(), answer.rootExecutionId(), null, material)
            .or(() -> answerOf(answer, check.get().agentId(), summaryOf(block)));
    }


    private Optional<RoomResult> plainAnswer(CheckSpotAnswer answer, Long agentId) {
        return answerOf(answer, agentId, parser.withoutBlock(answer.text()));
    }


    /** 줄 없이 글만 있는 결과 메시지다. 글이 비면 없다. */
    private Optional<RoomResult> answerOf(CheckSpotAnswer answer, Long agentId, String detail) {
        if (detail.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new RoomResult(
            RoomResult.VERSION, RoomResult.CHECK_ANSWER, resultMessages.agentOf(agentId), List.of(), answer.rootExecutionId(),
            detail));
    }


    /** 승인한 동작이나 맡긴 일의 결과를 적은 요약이다. 모델이 쓴 글이라 렌더링과 같이 이스케이프한다. 없으면 빈 글이다. */
    private static String summaryOf(CheckResultBlock block) {
        return block.summary() == null || block.summary().isBlank() ? "" : CheckAnswerRenderer.escape(block.summary());
    }


    /**
     * 블록의 발견을 처음 살펴보기와 같은 규칙으로 판정한 재료다. 자세히 보기는 보고 없는 점검 답의 렌더링이다. 렌더링은 새 발견이 없으면 요약을 빼지만, 이어진 답의
     * 요약은 끝난 일의 결과라 앞에 둔다.
     */
    private CheckResultMaterial material(CheckResultBlock block) {
        List<JudgedFinding> judged = block.findings().stream()
            .map(FindingJudgement::judge)
            .toList();
        List<JudgedFinding> fresh = judged.stream().filter(each -> each.kind() == FindingKind.NEW).toList();
        String detail = renderer.render(block, judged);
        String summary = summaryOf(block);
        if (fresh.isEmpty() && !summary.isEmpty()) {
            detail = summary + "\n\n" + detail;
        }
        return new CheckResultMaterial(fresh, block.questions(), block.sourceFailures(), detail);
    }


    /** 블록의 제안을 이어진 turn 의 실행 번호로 저장한다. 저장 실패가 결과 메시지를 막지 않게 로그만 남긴다. */
    private void saveSuggestions(Long rootExecutionId, CheckResultBlock block) {
        List<SuggestedItem> items = block.suggestions().stream()
            .map(each -> new SuggestedItem(each.id(), each.title(), each.text()))
            .toList();
        if (items.isEmpty() || rootExecutionId == null) {
            return;
        }
        try {
            followUps.proposeSuggestion(rootExecutionId, items);
        } catch (RuntimeException ex) {
            log.warn("이어진 살펴보기 답의 제안을 저장하지 못했다 executionId={} error={}", rootExecutionId, ex.getClass().getSimpleName());
        }
    }
}
