package com.bifos.assistant.taskcatalog.presentation;

import com.bifos.assistant.taskcatalog.application.dto.ResumeCard;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 맡길 일 탭 개인화 API 의 요청과 응답 모양이다. 계약은 {@code contracts/control-plane/chat.yaml} 의 {@code /api/v1/task-catalog} 경로가 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TaskCatalogDtos {

    /** 멈춤 열쇠 꼴이다. 승인과 넘기기 줄의 공개 번호, 선택 카드가 든 답 메시지 번호, 물은 실행 번호다. */
    static final String STOP_KEY = "action:[0-9a-fA-F-]{36}|ask:[0-9]{1,19}|question:[0-9]{1,19}";


    /** "이어서 하기" 절의 카드다. 멈춘 때 순이다. */
    public record ResumeCardsView(List<ResumeCardView> cards) {

        static ResumeCardsView of(List<ResumeCard> cards) {
            return new ResumeCardsView(cards.stream()
                .map(card -> new ResumeCardView(card.id(), card.title(), card.waitingFor(), card.stoppedAt()))
                .toList());
        }
    }

    /**
     * @param id 대표 멈춤 열쇠. 이어 하기와 숨기기가 보낸다
     * @param title 일 이름 후보
     * @param waitingFor 멈춘 자리
     * @param stoppedAt 멈춘 때
     */
    public record ResumeCardView(String id, String title, String waitingFor, Instant stoppedAt) {
    }

    /** @param id 누른 카드의 멈춤 열쇠 */
    public record StopRequest(@NotBlank @Pattern(regexp = STOP_KEY) String id) {
    }

    /**
     * @param id 숨길 카드의 멈춤 열쇠
     * @param requestKey 재전송을 한 사건으로 합치는 열쇠. 없으면 합치지 않는다
     */
    public record HideRequest(@NotBlank @Pattern(regexp = STOP_KEY) String id, String requestKey) {
    }
}
