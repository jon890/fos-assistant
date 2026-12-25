package com.bifos.assistant.orchestration.delegation.application.dto;

import com.bifos.assistant.chat.attachment.application.dto.SentTextHandover;

/**
 * 맡긴 실행 하나의 입력이다. 서버가 붙인 안내는 모델에게만 보이고, 관련 기억을 고르는 질문({@link #task})에는 들어가지 않는다. 안내가 섞이면 질문의 낱말이 늘어 짧은
 * 일의 관련 기억이 빠진다.
 *
 * @param stored 질문을 올려 일이 되면 하위 작업의 지시로 저장하는 글. 다시 시도할 때도 모델이 받아야 하는 원문 파일 안내가 앞에 붙어 있을 수 있다
 * @param text 모델에 보내는 글. 안내를 붙이지 않았으면 {@code stored} 와 같다
 * @param task 관련 기억을 고르는 글. 원문 파일 안내를 뗀 맡긴 글이고, 스킬을 부르는 머리 글이 붙은 입력이면 사용자의 지시만이다
 */
public record RunInput(String stored, String text, String task) {

    /** 맡긴 글에서 원문 파일 안내만 떼어 관련 기억을 고르는 입력이다. */
    public RunInput(String stored, String text) {
        this(stored, text, SentTextHandover.withoutNotice(stored));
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
        return instruction.isBlank() ? this : new RunInput(stored, text, instruction);
    }


    /** 모델에 보내는 글 앞에만 덧붙인다. */
    public RunInput prefixed(String prefix) {
        return new RunInput(stored, prefix + text, task);
    }
}
