package com.bifos.assistant.taskcatalog.presentation;

import com.bifos.assistant.taskcatalog.application.dto.SuggestionStart;
import com.bifos.assistant.taskcatalog.application.dto.SuggestionsView;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 할 일 화면 추천 탭 "비서의 제안" API 의 요청과 응답 모양이다. 계약은 {@code contracts/control-plane/chat/task-catalog.yaml} 의 {@code /api/v1/task-catalog/suggestions} 경로가 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TaskSuggestionDtos {

    /** 제안 번호의 꼴이다. 근거 열쇠의 해시(소문자 16진수 32자)다. */
    private static final Pattern ID = Pattern.compile("[0-9a-f]{32}");
    /** 한 번에 받는 본 카드 번호의 최대 수다. 하루 카드 수보다 넉넉하다. */
    private static final int SHOWN_MAX = 20;


    /** 번호 꼴이 아니면 {@code VALIDATION_FAILED} 다. */
    static String requireId(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "suggestion id must be 32 lowercase hex characters");
        }
        return id;
    }


    /**
     * @param state {@code NONE}, {@code PREPARING}, {@code READY}
     * @param cards {@code READY} 일 때만 있다
     */
    public record SuggestionsResponse(String state, List<SuggestionCardView> cards) {

        static SuggestionsResponse of(SuggestionsView view) {
            return new SuggestionsResponse(view.state().name(), view.cards().stream()
                .map(card -> new SuggestionCardView(card.id(), card.title(), card.description(), card.evidence(), card.goal(), card.steps(),
                    card.category()))
                .toList());
        }
    }

    /**
     * 제안 카드 하나다. 글은 모델이 쓴 값이라 화면은 글로만 그린다.
     *
     * @param id 근거 열쇠의 해시. 그날 안에서 같다
     * @param description 세 칸을 붙인 설명
     * @param evidence 근거 사실 한 줄. 버전 1 로 저장한 카드에는 없어 칸을 내지 않는다
     * @param goal 시작하면 보낼 목표 글
     * @param steps 번호 없는 단계
     * @param category 범주 이름
     */
    public record SuggestionCardView(String id, String title, String description, @JsonInclude(JsonInclude.Include.NON_NULL) String evidence,
        String goal, List<String> steps, String category) {
    }

    /**
     * 시작한 제안의 목표 글과 번호 없는 단계, 근거 한 줄이다.
     *
     * @param evidence 근거 사실 한 줄. 버전 1 로 저장한 카드에는 없어 칸을 내지 않는다
     */
    public record SuggestionStartView(String goal, List<String> steps, @JsonInclude(JsonInclude.Include.NON_NULL) String evidence) {

        static SuggestionStartView of(SuggestionStart start) {
            return new SuggestionStartView(start.goal(), start.steps(), start.evidence());
        }
    }

    /** @param ids 화면에 보인 카드의 번호. 제목, 근거, 위치, 머문 시간은 받지 않는다 */
    public record ShownSuggestionsRequest(
        @NotEmpty @Size(max = SHOWN_MAX) List<String> ids) {
    }

    /** @param requestKey 재전송을 한 사건으로 합치는 열쇠. 없으면 합치지 않는다 */
    public record HideSuggestionRequest(String requestKey) {
    }
}
