package com.bifos.assistant.finishedwork.application.dto;

import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.finishedwork.domain.type.FinishedKind;
import com.bifos.assistant.finishedwork.domain.type.FinishedState;
import java.time.Instant;
import java.time.LocalDate;

/**
 * 완료한 일 한 줄이다.
 *
 * @param key 줄 열쇠. {@code task:<번호>}, {@code work:<번호>}, {@code follow-up:<공개 번호>}, {@code approval:<공개 번호>},
 * {@code approvals:<첫 줄 공개 번호>}, {@code log:<공개 번호>}
 * @param day 끝난 시각의 서비스 시간대 날짜
 * @param title 할 일 제목, 승인 카드 제목, 작업 기록 요약. 맡긴 일은 null 이고 화면이 {@code agent} 로 카드 머리 글을 만든다
 * @param agent 맡긴 일을 맡은 에이전트. 맡긴 일이 아니면 null
 * @param chat 「대화에서 보기」 갈 곳. 갈 곳이 없으면 null
 */
public record FinishedItem(
    String key, FinishedKind kind, FinishedState state, Instant finishedAt, LocalDate day, String title, AgentLabel agent,
    FinishedDetail detail, ChatPlace chat) {
}
