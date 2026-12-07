package com.bifos.assistant.finishedwork.application.dto;

import java.time.Instant;
import java.util.List;

/**
 * 완료한 일 줄을 펼친 내용이다. 종류마다 쓰는 칸은 docs/features/chat/todo-screen/design.md 의 「펼친 내용(PR1)」 표가 갖고, 쓰지 않는 칸은 null 이나 빈
 * 목록이다. 모든 글은 이미 카드나 답에 있던 글이다.
 *
 * @param result 맡긴 일이 끝남이면 결과 답의 첫 문장
 * @param errorCode 맡긴 일이 실패면 상태를 정한 실행의 오류 코드, 승인한 일이 실행하지 못한 실패면 승인 줄의 까닭 코드
 * ({@code not_executable}, {@code hidden_args}, {@code connection_changed}, {@code policy_denied}). 화면이 사람 말로 바꾼다
 * @param dueAt 할 일의 기한
 * @param target 승인한 일은 플러그인 이름, 비서가 한 일은 대상 서비스나 사이트
 * @param acknowledgeNotice 승인한 일이 결과 모름일 때 카드가 보이던 안내의 종류. 원고 저장은 {@code CONTENT_DRAFT}, 그 밖은 {@code ACTION}
 * @param lines 맡긴 일 안에서 한 쓰기와 승인한 일. 끝난 시각 순
 * @param members 승인 묶음의 건들. 실행 순
 */
public record FinishedDetail(
    String result, String errorCode, Instant dueAt, String target, String acknowledgeNotice, List<FinishedLine> lines,
    List<FinishedMember> members) {


    public static final String CONTENT_DRAFT_NOTICE = "CONTENT_DRAFT";
    public static final String ACTION_NOTICE = "ACTION";

    public static FinishedDetail task(String result, String errorCode, List<FinishedLine> lines) {
        return new FinishedDetail(result, errorCode, null, null, null, lines, List.of());
    }


    public static FinishedDetail followUp(Instant dueAt) {
        return new FinishedDetail(null, null, dueAt, null, null, List.of(), List.of());
    }


    public static FinishedDetail approval(String target, String acknowledgeNotice, String errorCode, List<FinishedMember> members) {
        return new FinishedDetail(null, errorCode, null, target, acknowledgeNotice, List.of(), members);
    }


    public static FinishedDetail agent(String target) {
        return new FinishedDetail(null, null, null, target, null, List.of(), List.of());
    }
}
