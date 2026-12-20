package com.bifos.assistant.quality.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.quality.application.dto.EvalObservation.LoginObservation;
import com.bifos.assistant.quality.application.dto.ScenarioJudgement;
import com.bifos.assistant.quality.domain.EvalBundle.EvalExpect;

import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.quality.application.AnswerQualityJudge.AnswerMeaning;
import com.bifos.assistant.quality.application.AnswerQualityJudge.LinkState;
import com.bifos.assistant.quality.application.dto.CheckObservation;
import com.bifos.assistant.quality.application.dto.EvalObservation;
import com.bifos.assistant.quality.application.dto.ToolObservation;
import com.bifos.assistant.quality.application.dto.TurnObservation;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalResult.AnswerScore;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.task.application.TaskService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 묶음 평가 문항이 끝난 뒤 판정에 쓸 값을 모으고 답변 품질 기준의 점수를 낸다. {@link EvalRunner} 가 문항마다 부른다. */
@Component
@RequiredArgsConstructor
class EvalObservations {

    private final DeployCheckObserver observer;
    private final TaskService tasks;
    private final ConnectorActionRepository connectorActions;
    private final EvalCards cards;
    private final EvalLinkOpener linkOpener;
    private final ServiceTimeProperties serviceTime;
    private final SavedLogins savedLogins;
    private final ScenarioMeaningJudge judge;


    /**
     * 로그인 판정에 쓸 값을 모은다. 로그인 카드는 그 대화에서 비서 도구의 로그인 줄 가운데 가장 최근 것의 상태다. 저장한 로그인은 기대가 사이트를 적었을 때만
     * {@code since} 뒤에 값이 바뀌었는지 본다. 값은 풀지 않는다.
     */
    LoginObservation login(CurrentUser user, Long conversationId, EvalExpect expect, Instant since) {
        String loginCard = connectorActions.findFirstByUserIdAndConversationIdAndConnectorIdAndToolNameOrderByIdDesc(
            user.id(), conversationId, ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN)
            .map(card -> card.status() == null ? null : card.status().name())
            .orElse(null);
        Boolean changed = expect.savedLogin() == null ? null : savedLogins.changedSince(user.id(), expect.savedLogin().site(), since);
        return new LoginObservation(loginCard, changed);
    }


    /** 마지막 답이 문항의 {@code meaning} 과 같은 뜻인가. 판정 모델이 답하지 못했으면 비어 있다. */
    Optional<ScenarioJudgement> meaning(Long runId, CurrentUser evaluation, Agent primary, EvalQuestion question, EvalObservation observation) {
        return judge.matches(runId, evaluation, primary, question.expect().meaning(), observation.answer());
    }


    /** 답변 품질 문항에서 규칙으로 셀 수 없는 뜻이다. 물을 것이 없으면 모델을 부르지 않는다. 판정 모델이 답하지 못했으면 비어 있다. */
    Optional<AnswerMeaning> answerMeaning(Long runId, CurrentUser evaluation, Agent primary, EvalQuestion question, EvalObservation observation) {
        List<String> answers = observation.answers();
        boolean asksPhoto = false;
        if (!answers.isEmpty() && AnswerQualityJudge.PHOTO_REQUEST.equals(AnswerQualityJudge.checkOf(question))
            && !AnswerQualityJudge.drewImage(observation.tools())) {
            Optional<ScenarioJudgement> judged = judge.matches(runId, evaluation, primary, AnswerQualityJudge.PHOTO_MEANING, String.join("\n\n", answers));
            if (judged.isEmpty()) {
                return Optional.empty();
            }
            asksPhoto = judged.get().match();
        }
        boolean supplement = false;
        if (answers.size() > 1) {
            Optional<ScenarioJudgement> judged = judge.matches(runId, evaluation, primary,
                AnswerQualityJudge.WHOLE_MEANING + question.turns().getLast().text(), answers.getLast());
            if (judged.isEmpty()) {
                return Optional.empty();
            }
            supplement = !judged.get().match();
        }
        return Optional.of(new AnswerMeaning(asksPhoto, supplement));
    }


    /**
     * 답변 품질 기준으로 문항을 판정한다. 답에 든 링크를 열어 본다. 답이 없으면 null 이다. 옛 평가처럼 판정까지 가지 못한 문항이다.
     */
    AnswerScore scoreAnswer(EvalQuestion question, EvalObservation observation, Instant startedAt, AnswerMeaning meaning) {
        if (observation.answers().isEmpty()) {
            return null;
        }
        Map<String, LinkState> links = linkOpener.open(AnswerQualityJudge.sourceLinks(observation.answers()));
        return AnswerQualityJudge.score(AnswerQualityJudge.checkOf(question), observation.answers(), startedAt, links, observation.tools(), serviceTime.zone(),
            meaning);
    }


    /**
     * 판정에 쓸 값을 모은다. 답은 마지막으로 글이 있는 답이고, 도구는 문항의 모든 루트 트리에서 끝난 것이다. 끝나지 않은 도구 사건은 빼고 위임 자식
     * 실행의 사건까지 본다. 답변 품질 판정에는 글이 있는 답 모두와 끝난 도구 사건을 함께 넘긴다. 도구는 {@code toolsFrom} 번째(0부터) 루트부터 보고, 마지막 차례 기대의 도구는 {@code lastTurnFrom} 번째(차례마다 덮어써 마지막 차례가 연 첫 루트)부터 따로 모은다.
     * 동작 뒤 도구는 마지막 차례 동작 직전의 마지막 사건 번호 {@code afterActionEvent} 뒤에 적힌 도구 사건을 모은다. 기존 트리에서 이어 간 하위 작업의 호출도 든다. 동작이 없었으면(null) 비운다.
     */
    EvalObservation observe(CurrentUser evaluation, Long conversationId, UUID lastCard, int toolsFrom, int lastTurnFrom, Long afterActionEvent) {
        CheckObservation observation = observer.observe(evaluation, conversationId, false);
        String answer = "";
        List<String> answers = new ArrayList<>();
        List<ToolObservation> tools = new ArrayList<>();
        List<String> knowledgeRefs = new ArrayList<>();
        List<String> guideVerdicts = new ArrayList<>();
        for (int index = 0; index < observation.turns().size(); index++) {
            TurnObservation turn = observation.turns().get(index);
            if (turn.answer() != null && !turn.answer().isBlank()) {
                answer = turn.answer();
                answers.add(turn.answer());
            }
            tools.addAll(index >= toolsFrom ? turn.tools() : List.of());
            knowledgeRefs.addAll(turn.knowledgeRefs());
            guideVerdicts.addAll(turn.guideVerdicts());
        }
        List<String> toolNames = tools.stream().map(ToolObservation::toolName).toList();
        List<ToolObservation> lastTurnTools = observation.turns().stream().skip(lastTurnFrom).flatMap(turn -> turn.tools().stream()).toList();
        List<ToolObservation> afterActionTools = afterActionEvent == null ? List.of() : observer.toolsAfter(conversationId, afterActionEvent);
        List<String> instructions = new ArrayList<>();
        for (String taskId : EvalJudge.linkedTaskIds(answer)) {
            try {
                instructions.add(tasks.get(evaluation, UUID.fromString(taskId)).task().instruction());
            } catch (ApiException | IllegalArgumentException ex) {
                // 링크가 가리키는 작업이 없거나 남의 것이거나, 링크의 번호가 UUID 가 아니다. 지시문 없이 판정한다. 그 밖의 실패는 문항 실패로 올린다.
            }
        }
        String cardStatus = lastCard == null ? null : connectorActions.findByPublicId(lastCard).map(card -> card.status() == null ? null : card.status().name()).orElse(null);
        return new EvalObservation(answer, EvalJudge.completedToolNames(toolNames), instructions, cardStatus, answers, tools, knowledgeRefs, guideVerdicts,
            cards.planCard(evaluation, conversationId), lastTurnTools, cards.shownQuestions(evaluation, conversationId)).withHandoffGuide(cards.handoffGuide(evaluation, conversationId))
                .withAfterActionTools(afterActionTools)
                .withMidTurnJudgments(observer.midTurnJudgments(conversationId));
    }
}
