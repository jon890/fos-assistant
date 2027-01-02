package com.bifos.assistant.orchestration.delegation.application.dto;

import com.bifos.assistant.orchestration.delegation.domain.DelegationGuidance;
import com.bifos.assistant.chat.attachment.application.dto.SentTextHandover;
import com.bifos.assistant.chat.conversation.application.dto.AcceptedAccount;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaDecision;

/**
 * 맡긴 실행 하나의 입력이다. 서버가 붙인 안내는 모델에게만 보이고, 관련 기억을 고르는 질문({@link #task})에는 들어가지 않는다. 안내가 섞이면 질문의 낱말이 늘어 짧은
 * 일의 관련 기억이 빠진다.
 *
 * @param stored 질문을 올려 일이 되면 하위 작업의 지시로 저장하는 글. 다시 시도할 때도 모델이 받아야 하는 원문 파일 안내가 앞에 붙어 있을 수 있다
 * @param text 모델에 보내는 글. 안내를 붙이지 않았으면 {@code stored} 와 같다
 * @param task 관련 기억을 고르는 글. 원문 파일 안내를 뗀 맡긴 글이고, 스킬을 부르는 머리 글이 붙은 입력이면 사용자의 지시만이다
 * @param picked 비서가 맡기며 고른 모델 단계. 고르지 않았으면 null 이고 부모를 따른다
 * @param followed 이 실행이 이어 하는 앞 실행. 그 실행의 AI 계정으로 돈다. 새로 맡긴 일이면 null 이다
 * @param accepted 사람이 시킨 일을 받을 때 정한 AI 계정. {@code followed} 보다 먼저 본다. 없으면 null 이다
 * @param quota 질문을 저장하기 전에 본 하루 한도의 판정. 없으면 null 이고 실행을 시작할 때 본다
 * @param guidance 모델에만 보낸 선택 안내. 질문으로 일이 되면 지시와 따로 저장한다
 */
public record RunInput(String stored, String text, String task, PickedModel picked, Long followed, AcceptedAccount accepted,
    SharedQuotaDecision quota, DelegationGuidance guidance) {

    /** 맡긴 글에서 원문 파일 안내만 떼어 관련 기억을 고르는 입력이다. */
    public RunInput(String stored, String text) {
        this(stored, text, SentTextHandover.withoutNotice(stored), null, null, null, null, null);
    }


    /** 안내를 붙이지 않은 입력이다. */
    public static RunInput of(String stored) {
        return new RunInput(stored, stored);
    }


    /** 맡긴 글 끝에 안내를 붙인 입력이다. */
    public static RunInput withNote(String stored, String note) {
        return new RunInput(stored, stored + "\n\n" + note);
    }


    /** 관련 기억을 이 지시로만 고른다. 지시가 비었으면 그대로 둔다. */
    public RunInput askedAs(String instruction) {
        return instruction.isBlank() ? this : new RunInput(stored, text, instruction, picked, followed, accepted, quota, guidance);
    }


    /** 모델에 보내는 글 앞에만 덧붙인다. */
    public RunInput prefixed(String prefix) {
        return new RunInput(stored, prefix + text, task, picked, followed, accepted, quota, guidance);
    }


    /** 선택 안내는 모델에게만 덧붙이고 질문과 저장 지시에는 넣지 않는다. 질문으로 일이 되면 함께 저장할 별도 값도 둔다. */
    public RunInput guided(DelegationGuidance value) {
        return value == null ? this : new RunInput(stored, value.text() + text, task, picked, followed, accepted, quota, value);
    }


    /** 고른 단계로 돈다. null 이면 부모를 따른다. */
    public RunInput on(PickedModel model) {
        return new RunInput(stored, text, task, model, followed, accepted, quota, guidance);
    }


    /** 앞 실행을 이어 하는 입력이다. null 이면 새로 맡긴 일이다. */
    public RunInput following(Long executionId) {
        return new RunInput(stored, text, task, picked, executionId, accepted, quota, guidance);
    }


    /** 받을 때 정한 계정으로 도는 입력이다. null 이면 정해 두지 않은 일이다. */
    public RunInput onAccount(AcceptedAccount account) {
        return new RunInput(stored, text, task, picked, followed, account, quota, guidance);
    }


    /** 질문을 저장하기 전에 본 하루 한도의 판정을 실행까지 들고 간다. */
    public RunInput judged(SharedQuotaDecision decision) {
        return new RunInput(stored, text, task, picked, followed, accepted, decision, guidance);
    }
}
