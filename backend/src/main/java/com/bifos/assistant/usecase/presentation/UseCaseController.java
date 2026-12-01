package com.bifos.assistant.usecase.presentation;

import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.usecase.application.UseCases;
import com.bifos.assistant.usecase.application.dto.UseCaseBoard;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 사용 사례 탭이 읽는 묶음이다. 계약은 {@code docs/features/connectors/connector/README.md} 의 「플러그인 연결 API」 가 갖는다.
 *
 * <p>누구의 묶음인지는 로그인에서만 정한다.
 */
@RestController
@RequestMapping("/api/v1/use-cases")
@RequiredArgsConstructor
public class UseCaseController {
    private final UseCases useCases;
    private final CurrentUserProvider currentUser;


    @GetMapping
    public UseCaseBoard board() {
        return useCases.board(currentUser.require());
    }
}
