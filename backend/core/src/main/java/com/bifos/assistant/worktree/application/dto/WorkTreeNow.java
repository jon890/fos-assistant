package com.bifos.assistant.worktree.application.dto;

import com.bifos.assistant.connector.handoff.application.dto.TaskCardProgress;
import com.bifos.assistant.worktree.domain.type.WorkTreeWait;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;

/**
 * 작업의 지금 단계다. 서버는 구조만 주고 화면 글은 웹이, 모델 글은 서버가 이 구조에서 만든다(docs/features/agent/work-tree/design.md 의 「지금 단계」,
 * DECISION10).
 *
 * @param waitFor 사람이 할 일. 진행 중이면 null. 응답 칸 이름은 설계의 {@code wait} 다({@code Object.wait} 와 겹쳐 자바 이름만 다르다)
 * @param need 넘기기 단계({@code HandoffNeed} 의 소문자 이름). 넘기기를 기다릴 때만 찬다
 * @param label 기다리는 것의 이름. 승인 제목, 넘기기의 플러그인 이름, 질문 첫 글, 큰 작업 안이면 기다리는 하위 작업 이름. 없으면 null
 * @param progress 진행 중 맡긴 일 카드의 한 줄. 카드 응답의 {@code progress} 그대로다. 없으면 null
 * @param done 큰 작업의 끝난 하위 작업 수. 하위 작업이 둘 이상일 때만 찬다
 * @param total 큰 작업의 전체 하위 작업 수. 하위 작업이 둘 이상일 때만 찬다
 * @param dueAt 할 일의 기한. 없으면 null
 * @param refusal 사람이 확인하지 않은 실행하지 못한 승인의 까닭 코드. 그 승인 때문에 대기일 때만 찬다
 * @param retry 그 승인을 다시 시도할 수 있다. 정책이 막은 것이 아니고 그 카드가 돌고 있지 않을 때 참이다. 단계 목록이 비는 승인 한 건에도 화면이 단추를 고르게 서버가
 * 정한다
 */
public record WorkTreeNow(
    @JsonProperty("wait") WorkTreeWait waitFor,
    String need,
    String label,
    TaskCardProgress progress,
    Integer done,
    Integer total,
    Instant dueAt,
    String refusal,
    boolean retry) {
}
