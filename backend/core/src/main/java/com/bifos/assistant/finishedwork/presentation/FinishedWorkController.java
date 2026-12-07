package com.bifos.assistant.finishedwork.presentation;

import com.bifos.assistant.finishedwork.application.FinishedWorkService;
import com.bifos.assistant.finishedwork.application.dto.FinishedWorkView;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 「할 일」 화면의 완료한 일 경로다. 계약은 {@code docs/features/chat/todo-screen/design.md} 의 「완료한 일 응답(PR1)」 이 갖는다.
 *
 * <p>주인은 웹 토큰의 사용자다. 인자가 없으면 오늘을 포함한 7일, {@code before} 를 주면 그 날 앞 7일이다(docs/features/agent/work-tree/design.md 의
 * 「완료 열 넓히기(PR1)」).
 */
@RestController
@RequestMapping("/api/v1/finished-work")
@RequiredArgsConstructor
public class FinishedWorkController {
    private final FinishedWorkService finishedWork;
    private final CurrentUserProvider currentUser;


    @GetMapping
    public FinishedWorkView list(
        @RequestParam(name = "before", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate before) {
        return finishedWork.list(currentUser.require(), before);
    }
}
