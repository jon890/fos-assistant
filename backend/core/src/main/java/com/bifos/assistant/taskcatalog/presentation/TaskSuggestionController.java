package com.bifos.assistant.taskcatalog.presentation;

import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.taskcatalog.application.SuggestionCards;
import com.bifos.assistant.taskcatalog.presentation.TaskSuggestionDtos.HideSuggestionRequest;
import com.bifos.assistant.taskcatalog.presentation.TaskSuggestionDtos.ShownSuggestionsRequest;
import com.bifos.assistant.taskcatalog.presentation.TaskSuggestionDtos.SuggestionStartView;
import com.bifos.assistant.taskcatalog.presentation.TaskSuggestionDtos.SuggestionsResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 할 일 화면 추천 탭의 "비서의 제안" 이다(docs/features/agent/task-catalog/design.md 의 「제안의 하루와 상태(PR3)」, 「숨기기와 시작 기록(PR3)」). 모든 경로가 웹 JWT 의
 * 사용자 것만 읽고 쓴다. 관리자와 그룹 경로가 없다.
 */
@RestController
@RequestMapping("/api/v1/task-catalog/suggestions")
@RequiredArgsConstructor
public class TaskSuggestionController {

    private final CurrentUserProvider currentUser;
    private final SuggestionCards cards;


    /** 그날 상태와 카드다. 실행을 열지 않아 화면이 몇 초마다 다시 읽는다. */
    @GetMapping
    public SuggestionsResponse state() {
        return SuggestionsResponse.of(cards.state(currentUser.require()));
    }


    /** 탭을 열 때 한 번 보낸다. 그날 줄이 없거나 실패했으면 실행을 열고 {@code PREPARING} 을 돌려준다. */
    @PostMapping("/prepare")
    public SuggestionsResponse prepare() {
        return SuggestionsResponse.of(cards.prepare(currentUser.require()));
    }


    /** 화면에 보인 카드의 번호를 적는다. 요청자의 그날 카드가 아닌 번호는 조용히 버린다. */
    @PostMapping("/shown")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void shown(@Valid @RequestBody ShownSuggestionsRequest request) {
        cards.seen(currentUser.require(), request.ids().stream().map(TaskSuggestionDtos::requireId).toList());
    }


    /** 그 제안을 시작했다고 적고 목표 글과 단계를 돌려준다. 화면이 시작 글로 만들어 기본 대화에 보낸다. */
    @PostMapping("/{id}/start")
    public SuggestionStartView start(@PathVariable String id) {
        return SuggestionStartView.of(cards.start(currentUser.require(), TaskSuggestionDtos.requireId(id)));
    }


    @PostMapping("/{id}/hide")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void hide(@PathVariable String id,
        @Valid @RequestBody(required = false) HideSuggestionRequest request) {
        cards.hide(currentUser.require(), TaskSuggestionDtos.requireId(id), request == null ? null : request.requestKey());
    }


    /** 그 제안을 그날 목록에서 빼고 빼 달라고 했다고 적는다. 다음 제안에서 같은 근거를 막지 않는다. */
    @PostMapping("/{id}/exclude")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void exclude(@PathVariable String id) {
        cards.exclude(currentUser.require(), TaskSuggestionDtos.requireId(id));
    }


    @PostMapping("/{id}/restore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void restore(@PathVariable String id) {
        cards.restore(currentUser.require(), TaskSuggestionDtos.requireId(id));
    }
}
