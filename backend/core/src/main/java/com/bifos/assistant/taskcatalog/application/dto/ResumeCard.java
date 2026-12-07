package com.bifos.assistant.taskcatalog.application.dto;

import java.time.Instant;

/**
 * 맡길 일 탭 "이어서 하기" 절의 카드 하나다(docs/features/agent/task-catalog/design.md 의 「이어서 하기 원본(PR3)」). 모델을 부르지 않고 멈춘 일 판정이 고른
 * 값을 그대로 쓴다.
 *
 * @param id 대표 멈춤 열쇠({@code action:<공개 번호>}, {@code ask:<메시지 번호>}, {@code question:<실행 번호>}). 누름과 숨기기가 이 값을 보낸다
 * @param title 일 이름 후보. 사용자 글이나 모델이 쓴 값일 수 있어 화면은 글로만 그린다
 * @param waitingFor 멈춘 자리(사이트 로그인, 플러그인 승인, 선택 카드 이름표)
 * @param stoppedAt 멈춘 때
 */
public record ResumeCard(String id, String title, String waitingFor, Instant stoppedAt) {
}
