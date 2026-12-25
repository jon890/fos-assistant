package com.bifos.assistant.orchestration.application.dto;

/**
 * 맡긴 실행 하나의 입력이다. 서버가 붙인 안내는 모델에게만 보이고, 관련 기억을 고르는 질문과 저장하는 지시에는 들어가지 않는다. 안내가 섞이면 질문의 낱말이 늘어 짧은
 * 일의 관련 기억이 빠진다.
 *
 * @param task 맡긴 글. 관련 기억을 고르고, 질문을 올려 일이 되면 하위 작업의 지시로 저장한다
 * @param text 모델에 보내는 글. 안내를 붙이지 않았으면 {@code task} 와 같다
 */
public record RunInput(String task, String text) {

    /** 안내를 붙이지 않은 입력이다. */
    public static RunInput of(String task) {
        return new RunInput(task, task);
    }


    /** 맡긴 글 끝에 안내를 붙인 입력이다. */
    public static RunInput withNote(String task, String note) {
        return new RunInput(task, task + "\n\n" + note);
    }


    /** 모델에 보내는 글 앞에만 덧붙인다. */
    public RunInput prefixed(String prefix) {
        return new RunInput(task, prefix + text);
    }
}
