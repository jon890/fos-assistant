package com.bifos.assistant.finishedwork.application.dto;

/**
 * 비서가 바로 실행한 쓰기가 속한 답이다. 저장하지 않고 요청마다 대화에서 읽는다(todo-screen 스펙 DECISION25).
 *
 * @param sentence 답의 첫 문장. 답이 없거나, 성공으로 끝나지 않았거나, 읽을 수 없으면 null
 * @param ask 사람이 직접 쓴 부탁을 줄인 글. 없거나 읽을 수 없으면 null
 * @param questionMessageId 같은 부탁에서 나온 재시도를 묶을 질문 번호. 없으면 null
 * @param succeeded 루트 실행이 성공으로 끝났는가
 */
public record WriteTurn(String sentence, String ask, Long questionMessageId, boolean succeeded) {

    /** 답도 부탁도 모르는 쓰기다. */
    public static final WriteTurn NONE = new WriteTurn(null, null, null, false);
}
