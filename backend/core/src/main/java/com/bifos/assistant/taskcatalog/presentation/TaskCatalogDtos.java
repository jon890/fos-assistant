package com.bifos.assistant.taskcatalog.presentation;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 맡길 일 개인화 API(추천 탭과 보드 대기 카드)의 요청과 응답 모양이다. 계약은 {@code contracts/control-plane/chat/task-catalog.yaml} 의 {@code /api/v1/task-catalog} 경로가 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TaskCatalogDtos {

    /** 멈춤 열쇠 꼴이다. 승인과 넘기기 줄의 공개 번호, 선택 카드가 든 답 메시지 번호, 물은 실행 번호다. */
    static final String STOP_KEY = "action:[0-9a-fA-F-]{36}|ask:[0-9]{1,19}|question:[0-9]{1,19}";


    /** @param id 누른 카드의 멈춤 열쇠 */
    public record StopRequest(@NotBlank @Pattern(regexp = STOP_KEY) String id) {
    }
}
