package com.bifos.assistant.orchestration.subtask.application;

import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskWaitState;
import com.bifos.assistant.orchestration.subtask.application.port.BlockedPurchases;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.DelegatedAskRepository;
import com.bifos.assistant.usage.execution.infra.projection.DelegatedAskRow;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 질문이 하위 작업을 멈추는지 정하고, 이어 가는 실행의 대상과 그 실행에 넘길 글을 만든다. 글의 문구가 바뀌면 여기를 고친다. */
@Component
@RequiredArgsConstructor
class DelegatedAskResumes {

    /** 사람이 답한 질문을 다시 실행 입력에 넣을 때 앞에 둔다. 답하지 않은 질문을 어떻게 정할지는 맡은 에이전트가 판단한다. */
    static final String ANSWERED_HEADER = "사람이 질문 카드에 답했다. 답에 맞춰 멈춘 단계부터 이어 간다. 이미 조회한 것은 다시 조회하지 않는다. "
        + "답이 「" + AskContent.UNANSWERED + "」 인 질문은 다시 묻지 않고 알맞게 정해 진행하고, 무엇을 어떻게 정했는지 결과에 적되 그것을 알려 주면 더 좁히거나 다시 하겠다는 말은 붙이지 않는다. 정할 수 없으면 그 부분을 결과에 알린다. "
        + "다만 결제, 보내기, 지우기, 바깥 서비스에 저장하기처럼 사람의 확인이나 본인의 입력이 필요한 일은 답을 받은 것으로 보지 않는다. 정해진 승인이나 넘기기를 거치고, 그 길이 없으면 하지 않고 결과에 알린다.";
    /** 답 줄 뒤에 둔다. 앞으로도 쓸 선택인지는 모델이 정한다(스펙 DECISION6, DECISION19). */
    static final String REMEMBER_HINT = "앞으로도 쓸 선택이라고 보면 개인 맥락 주제 문서로 남긴다. 질문 카드 답에서 넓혀 남긴 것임을 알리도록 "
        + "요약 한 줄(summary, 별도 요약 칸이 없으면 요약에 쓰일 제목)과 본문에 ‘질문 카드에서 고름’이라는 말을 그대로 넣는다. "
        + "결과 글에 남긴 것을 알린다. 한 번만 쓸 답이면 남기지 않는다. 답하지 않은 것은 사용자의 선택으로 남기지 않는다.";

    /**
     * 구매 단추를 막아 멈춘 일의 답 뒤에 둔다. 단추를 막은 답에 적으면 비서가 카드를 만들 때 직접 누르기를 먼저 권한다. 그래서 사용자가 답한 뒤에만 알린다. 답의 뜻은
     * 비서가 읽고 정하고, 넘길 때 화면 도구가 판단 모델로 다시 확인한다.
     */
    static final String TAKEOVER_HINT = "구매 단추를 막아 멈췄던 일이다. 위 답이 그 화면을 직접 하겠다는 뜻이 분명할 때만, 링크만 주고 끝내지 않고 browser_handoff 에 type user_asked 로 지금 화면을 넘긴다. "
        + "다른 답이면 막은 그 구매 단추를 넘기거나 직접 누르기를 권하지 않는다. 승인한 구매의 결제는 정해진 대로 네가 제출하고, 그 뒤의 본인 인증이나 사람 확인만 사용자에게 넘긴다";

    /** 고르기 카드에서 먼저 골라 이어 갈 때, 아직 답이 없는 질문 앞에 둔다. 무엇이 정해졌고 무엇을 다시 물을지는 모델이 정한다. */
    static final String UNANSWERED_HEADER = "사람이 고르기 카드에서 먼저 골라 일을 이어 간다. 아래 질문에는 아직 답하지 않았다. 카드에서 고른 것으로 정해진 질문은 다시 묻지 않는다. "
        + "나머지는 질문 카드에 열려 있고, 답하면 다음에 이어 갈 때 받는다. 열려 있어도 서버가 그 답을 기다려 멈추지는 않는다. 답이 필요 없는 일을 먼저 한다. 그 답이 없으면 더 할 수 없을 때만 그 질문을 ask_user 로 다시 올리고 이 실행을 끝낸다. "
        + "무엇이든 새로 물으면 네가 앞에 올린 질문은 모두 닫히므로, 아직 답이 필요한 질문은 같은 호출의 questions 에 함께 넣는다. 답하지 않은 것을 허락으로 보지 않는다. 구매 승인은 카드의 마지막 선택만 받는다. ";
    /** 새 질문을 올려 답 없이 닫힌 앞 질문 앞에 둔다. 새 질문이 같은 것을 물었는지 서버는 모르므로 정해졌는지는 모델이 정한다. */
    static final String REPLACED_HEADER = "아래 질문은 뒤에 새 질문을 올려 답을 받지 못한 채 닫혔다. 뒤에 받은 답이나 카드에서 고른 것으로 정해졌으면 답을 받은 것으로 보고 다시 묻지 않는다. "
        + "지금 열려 있는 질문이 같은 것을 물으면 이 질문은 따로 묻지 않고 열린 질문의 안내를 따른다. 정해지지 않았고 그 답이 없으면 더 할 수 없을 때만 ask_user 로 한 번 묻고 이 실행을 끝낸다. 묻지 않고 끝내면 답을 기다리지 않고 일이 끝난다. 답하지 않은 것을 허락으로 보지 않는다. ";
    /** 사람이 아직 마지막 선택을 마치지 않았을 때 {@link #UNANSWERED_HEADER} 뒤에 둔다. */
    static final String CONFIRM_FIRST = "결제, 보내기, 지우기, 바깥 서비스에 저장하기를 묻던 질문이면 답을 받기 전에는 하지 않는다.";
    /** 결제까지 맡긴 마지막 선택을 누르기 전에 올라온 질문을 알릴 때 {@link #UNANSWERED_HEADER} 뒤에 둔다. 함께 넘기는 주문 제출 지시와 어긋나지 않게 이 구매의 결제만 뺀다. */
    static final String CONFIRM_OTHERS_FIRST = "이 구매의 결제 확인은 카드의 마지막 선택으로 끝났다. 보내기, 지우기, 바깥 서비스에 저장하기와 다른 결제는 답을 받기 전에 하지 않는다.";
    /** 마지막 선택을 누른 뒤에 올라온 질문을 알릴 때 둔다. 배송지가 다르다는 물음처럼 사람이 선택할 때 몰랐던 것이라 그 선택이나 오른 금액의 수락으로 정해지지 않는다. */
    static final String ASKED_AFTER_CHOICE = "아래 질문은 사람이 마지막 선택을 누른 뒤에 올라왔다. 마지막 선택과 금액 수락은 이 질문의 답이 아니다. "
        + "함께 받은 주문 제출 지시가 있어도 답을 받기 전에는 이 구매의 주문도 제출하지 않는다. 결제, 보내기, 지우기, 바깥 서비스에 저장하기도 하지 않는다.";
    /** 올라온 일의 답 뒤에 둔다. 기억에 남는 것은 서버가 저장한 것뿐이라 모델이 저장했다고 답하지 않게 한다(스펙 DECISION23). */
    static final String SAVED_ONLY_HINT = "이 일에서 기억에 저장되는 것은 위에 저장 결과로 적힌 것뿐이다. 기억 쓰기 도구를 부르지 않는다. "
        + "저장을 고른 답인데 저장 결과가 없으면 저장하지 않았다고 결과 글에 적는다.";

    private final DelegatedAskRepository asks;
    private final DelegatedAsks stored;
    private final AgentExecutionRepository executions;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final BlockedPurchases blockedPurchases;


    /**
     * 그 하위 작업의 넘기기와 승인 기다림에 질문의 기다림을 합친다. 하위 작업의 실행(자신과 손자) 가운데 열린 질문이 있으면 사람 손을 기다린다. 하위 작업 자신의
     * 실행이 물었고 {@code since} 뒤에 답했으면 그 답이 넘길 글이다(설계 「멈춤과 이어 가기」). 하위 작업이 끝 상태가 아닐 때 부른다.
     *
     * <p>사람이 고르기 카드에서 골랐으면 열린 질문이 막지 않는다. 그렇게 이어 간 뒤에도 그 질문은 막지 않지만 열려 있어 답을 받는다(설계 「고르기 카드와 겹친 질문」).
     */
    SubtaskWaitState merge(DelegatedSubtask subtask, Instant since, SubtaskWaitState base) {
        List<DelegatedAskRow> rows = stored.current(subtask);
        if (rows.isEmpty()) {
            return base;
        }
        boolean open = !base.picked() && rows.stream().anyMatch(row -> row.getAnsweredAt() == null && !stored.passed(subtask, row, since));
        String answered = resumeInput(subtask, rows, since);
        List<String> inputs = new ArrayList<>(base.inputs());
        if (!answered.isEmpty()) {
            inputs.add(answered);
        }
        return new SubtaskWaitState(base.human() || open, base.executing(), inputs, base.timedOut(), base.picked(), base.purchaseChosenAt(), base.pending());
    }


    /**
     * 다시 실행할 때 넘길 자기 질문의 답 글이다. 기준 실행({@code since}) 뒤에 답한, 하위 작업 자신의 실행이 물은 질문만 넣는다. 손자의 질문은 손자 이어
     * 가기가 다룬다.
     *
     * @return 넘길 답이 없으면 빈 글
     */
    String resumeInput(DelegatedSubtask subtask, Instant since) {
        return resumeInput(subtask, stored.current(subtask), since);
    }


    /**
     * 답하지 않은 채 지나온 질문과 새 질문이 대신해 답 없이 닫힌 질문을 이어 가는 실행에 알리는 글이다. 없으면 빈 글이다. 질문 글은 손자가 쓴 것일 수 있어 감싼다.
     *
     * @param purchaseChosenAt 결제까지 맡긴 마지막 선택이 아직 살아 있으면 그것을 누른 시각, 아니면 null. 알릴 질문이 있을 때만 읽는다
     */
    String unansweredInput(DelegatedSubtask subtask, Instant since, Supplier<Instant> purchaseChosenAt) {
        if (since == null) {
            return "";
        }
        // 이 실행은 이제 시작하므로 기준 실행까지 올린 질문은 모두 지나온 것이다
        List<DelegatedAskRow> all = asks.findBySubtask(subtask.id());
        List<DelegatedAskRow> rows = all.stream()
            .filter(row -> row.getAnsweredAt() == null && !DelegatedAsks.closedQuestion(row, subtask.queuedAt()) && stored.askedInSucceededRun(subtask, row))
            .toList();
        if (questionLines(rows).isEmpty()) {
            return "";
        }
        Instant chosenAt = purchaseChosenAt.get();
        return Stream.of(withGuide(UNANSWERED_HEADER, rows.stream().filter(row -> !DelegatedAsks.replaced(row, all)).toList(), chosenAt),
            withGuide(REPLACED_HEADER, rows.stream().filter(row -> DelegatedAsks.replaced(row, all)).toList(), chosenAt))
            .filter(part -> !part.isEmpty()).collect(Collectors.joining("\n\n"));
    }


    /** 답 없는 질문에 답 전에 하지 말 것을 붙인다. 마지막 선택을 누르기 전과 뒤에 올라온 질문은 안내가 다르다. 질문이 없으면 빈 글이다. */
    private String withGuide(String header, List<DelegatedAskRow> rows, Instant chosenAt) {
        if (questionLines(rows).isEmpty()) {
            return "";
        }
        if (chosenAt == null) {
            return header + CONFIRM_FIRST + "\n" + ExternalData.wrap(questionLines(rows));
        }
        String before = questionLines(rows.stream().filter(row -> row.getAskedAt().isBefore(chosenAt)).toList());
        String after = questionLines(rows.stream().filter(row -> !row.getAskedAt().isBefore(chosenAt)).toList());
        return header + Stream.of(before.isEmpty() ? "" : CONFIRM_OTHERS_FIRST + "\n" + ExternalData.wrap(before),
            after.isEmpty() ? "" : ASKED_AFTER_CHOICE + "\n" + ExternalData.wrap(after)).filter(part -> !part.isEmpty()).collect(Collectors.joining("\n\n"));
    }


    private String questionLines(List<DelegatedAskRow> rows) {
        return rows.stream()
            .map(stored::content)
            .flatMap(Optional::stream)
            .flatMap(content -> content.questions().stream())
            .map(question -> "- " + question.title() + ": " + question.text())
            .collect(Collectors.joining("\n"));
    }


    /** 시작하는 실행의 입력에 들지 않았을 수 있는 답을 그 실행 뒤의 답으로 넘긴다. 답 저장과 같은 사용자 잠금에서 부른다. */
    void carryAnswers(Long subtaskId, Long executionId, Instant startedAt, Instant now) {
        executions.findById(executionId).ifPresent(execution -> asks.carryAnswers(subtaskId, execution.hermesSessionId(), startedAt, now));
    }


    /**
     * 다음 시도가 이어 갈 손자 질문이다. 지금 지시로 올린 손자 질문 가운데 답했지만 아직 이어 가지 않은 것이고, 여럿이면 먼저 답한 것이다. 이어 갔다는 것은 그 손자
     * session 으로 답한 뒤에 시작한 실행이 끝났거나 아직 돈다는 뜻이다. Hermes 가 바빴거나 제출 전에 멈췄거나 브라우저 차례를 기다리는 시도는 뺀다
     * (설계 「손자의 질문」 의 다음 시도의 대상).
     */
    Optional<DelegatedAskRow> nextGrandchild(DelegatedSubtask subtask) {
        return stored.current(subtask).stream()
            .filter(row -> grandchild(subtask, row) && row.getAnsweredAt() != null && row.getHermesSessionId() != null)
            .filter(row -> subtaskExecutions.countStartedInSessionSince(subtask.id(), row.getHermesSessionId(), row.getAnsweredAt()) == 0)
            .min(Comparator.comparing(DelegatedAskRow::getAnsweredAt).thenComparing(DelegatedAskRow::getExecutionId));
    }


    /** 손자 이어 가기의 입력이다. 그 손자 질문의 답 글만 넣는다. 넘기기와 승인의 글은 하위 작업 자신의 다음 시도가 받는다. */
    String grandchildInput(DelegatedSubtask subtask, DelegatedAskRow row) {
        return answered(subtask, List.of(row));
    }


    private String resumeInput(DelegatedSubtask subtask, List<DelegatedAskRow> rows, Instant since) {
        return answered(subtask, rows.stream()
            .filter(row -> row.getAnsweredAt() != null && (since == null || row.getAnsweredAt().isAfter(since)))
            .filter(row -> !grandchild(subtask, row))
            .toList());
    }


    /** 하위 작업 안에서 맡긴 실행(손자)의 질문이다. 부모 실행이 같은 하위 작업에 있다. */
    private static boolean grandchild(DelegatedSubtask subtask, DelegatedAskRow row) {
        return Objects.equals(row.getParentSubtaskId(), row.getSubtaskId())
            || subtask.promoted() && row.getParentExecutionId() == null
                && !Objects.equals(row.getHermesSessionId(), subtask.correlationSessionId());
    }


    /** 질문마다 {@code <header>: <고른 답>} 한 줄이다. 웹의 카드 답 형식과 같은 모양이다. 고른 저장이 있으면 그 결과를 뒤에 한 줄씩 붙인다. */
    private static String answerLines(AskContent content) {
        StringBuilder lines = new StringBuilder();
        for (int index = 0; index < content.questions().size(); index++) {
            lines.append('\n').append(content.questions().get(index).title()).append(": ")
                .append(String.join(", ", content.answers().get(index)));
        }
        content.settledSaves().forEach(save -> lines.append('\n').append(save.resultLine()));
        return lines.toString();
    }


    /** 답한 질문들의 답 글이다. 사람이 맡긴 일이어도 카드의 저장 결과가 있으면 기억에 남기라는 말을 붙이지 않는다. 서버가 이미 저장했거나 저장하지 않기로 했다. */
    private String answered(DelegatedSubtask subtask, List<DelegatedAskRow> rows) {
        List<AskContent> contents = rows.stream().flatMap(row -> stored.content(row).stream()).filter(AskContent::hasAnswers).toList();
        if (contents.isEmpty()) {
            return "";
        }
        boolean settled = contents.stream().anyMatch(content -> !content.settledSaves().isEmpty());
        String hint = subtask.promoted() ? "\n" + SAVED_ONLY_HINT : settled ? "" : "\n" + REMEMBER_HINT;
        return ANSWERED_HEADER + contents.stream().map(DelegatedAskResumes::answerLines).collect(Collectors.joining()) + hint
            + (blockedPurchases.leftBy(subtask.id()) ? "\n" + TAKEOVER_HINT : "");
    }
}
