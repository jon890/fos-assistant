package com.bifos.assistant.quality.screenaction.application;

import com.bifos.assistant.followup.application.dto.ConfirmCardState;
import com.bifos.assistant.quality.domain.EvalAction;
import com.bifos.assistant.quality.domain.EvalBundle.EvalExpect;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import java.util.Arrays;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 묶음을 읽을 때 차례 동작과 동작 결과 기대의 칸을 검사한다(docs/features/admin/eval-screen-actions/design.md 의 「차례 동작」). 틀리면 묶음 읽기와 같은
 * 문구의 {@link IllegalStateException} 으로 기동을 멈춘다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class EvalActionChecks {

    /** {@code ask-answer} 의 {@code pick} 에 적는 1부터 센 선택지 번호다. */
    private static final Pattern ORDINAL = Pattern.compile("[1-9][0-9]?");


    /**
     * 차례 동작의 칸이 종류에 맞는다. 다른 종류의 칸을 적으면 쓰이지 않아 문항이 뜻과 다르게 돈다. 틀린 동작은 문항이 돌 때가 아니라 기동 때 막는다.
     *
     * @param name 묶음 파일 이름
     */
    public static void action(String name, String questionId, EvalTurn turn, EvalAction action) {
        if (action.type() == null) {
            throw invalid(name, "question " + questionId + " has an action without type");
        }
        String type = action.type().key();
        boolean pressSet = action.press() != null;
        boolean answerSet = action.pick() != null || action.text() != null;
        switch (action.type()) {
            case FOLLOW_UP_CONFIRM -> {
                if (!EvalAction.DONE.equals(action.press()) && !EvalAction.KEEP.equals(action.press()) || answerSet) {
                    throw invalid(name, "question " + questionId + " has a " + type + " action without press done or keep");
                }
            }
            case ASK_ANSWER -> {
                boolean pickValid = action.pick() != null && (EvalAction.RECOMMENDED.equals(action.pick())
                    || EvalAction.NOT_RECOMMENDED.equals(action.pick()) || ORDINAL.matcher(action.pick()).matches());
                boolean textValid = action.text() != null && !action.text().isBlank();
                if (pressSet || pickValid == textValid || action.pick() != null && !pickValid) {
                    throw invalid(name, "question " + questionId + " has a " + type + " action that needs exactly one valid pick or text");
                }
                if (turn.delegatedAsk() != null && turn.delegatedAsk().answer() != null) {
                    // 같은 질문 카드에 두 번 답하게 된다
                    throw invalid(name, "question " + questionId + " answers the delegated question twice");
                }
            }
            case APPROVAL_UNEXECUTED, APPROVAL_CLOSE -> {
                if (pressSet || answerSet) {
                    throw invalid(name, "question " + questionId + " has a " + type + " action with fields it does not read");
                }
            }
        }
    }


    /** 동작 결과 판정은 그 결과를 만드는 동작이 문항에 있어야 한다. 없으면 판정이 늘 미달이거나 뜻이 없다. */
    public static void expect(String name, EvalQuestion question, EvalExpect expect) {
        if (expect.followUpConfirm() != null
            && Arrays.stream(ConfirmCardState.values()).noneMatch(state -> state.name().equals(expect.followUpConfirm()))) {
            throw invalid(name, "question " + question.id() + " expects an unknown follow-up confirm state " + expect.followUpConfirm());
        }
        requireAction(name, question, expect.askResumed(), EvalActionType.ASK_ANSWER, "askResumed");
        requireAction(name, question, expect.approvalAcknowledged(), EvalActionType.APPROVAL_CLOSE, "approvalAcknowledged");
    }


    private static void requireAction(String name, EvalQuestion question, boolean expected, EvalActionType type, String field) {
        if (expected && question.turns().stream().noneMatch(turn -> turn.has(type))) {
            throw invalid(name, "question " + question.id() + " expects " + field + " without a " + type.key() + " action");
        }
    }


    private static IllegalStateException invalid(String name, String reason) {
        return new IllegalStateException("invalid eval bundle " + name + ": " + reason);
    }
}
