package com.bifos.assistant.orchestration.application.dto;

import com.bifos.assistant.chat.attachment.application.dto.SentTextHandover;

/**
 * 맡긴 실행 하나의 입력이다. 서버가 붙인 안내는 모델에게만 보이고, 관련 기억을 고르는 질문({@link #task})에는 들어가지 않는다. 안내가 섞이면 질문의 낱말이 늘어 짧은
 * 일의 관련 기억이 빠진다.
 *
 * @param stored 질문을 올려 일이 되면 하위 작업의 지시로 저장하는 글. 다시 시도할 때도 모델이 받아야 하는 원문 파일 안내가 앞에 붙어 있을 수 있다
 * @param text 모델에 보내는 글. 안내를 붙이지 않았으면 {@code stored} 와 같다
 */
public record RunInput(String stored, String text) {

    /** 안내를 붙이지 않은 입력이다. */
    public static RunInput of(String stored) {
        return new RunInput(stored, stored);
    }


    /** 맡긴 글 끝에 안내를 붙인 입력이다. */
    public static RunInput withNote(String stored, String note) {
        return new RunInput(stored, stored + "\n\n" + note);
    }


    /** 원문 파일 안내를 뗀 맡긴 글이다. 관련 기억을 이 글로 고른다. */
    public String task() {
        return SentTextHandover.withoutNotice(stored);
    }


    /** 모델에 보내는 글 앞에만 덧붙인다. */
    public RunInput prefixed(String prefix) {
        return new RunInput(stored, prefix + text);
    }
}
