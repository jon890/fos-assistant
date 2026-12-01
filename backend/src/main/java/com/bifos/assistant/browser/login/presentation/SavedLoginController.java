package com.bifos.assistant.browser.login.presentation;

import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.presentation.SavedLoginDtos.EnabledRequest;
import com.bifos.assistant.browser.login.presentation.SavedLoginDtos.ListView;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 「내 브라우저」 의 「저장한 로그인」 경로다. 계약은 docs/features/in-chat-login/design.md 의 「PR2 목록 API」 가 갖는다.
 *
 * <p>요청자는 웹 토큰의 사용자이고 주소의 사이트는 그 사용자의 줄에서만 찾는다. 남의 사이트는 없는 것과 같은 404 다. 기능이 꺼져도 목록,
 * 스위치, 지우기는 된다(스펙 DECISION24). 바꾼 뒤에는 새 목록을 돌려준다.
 */
@RestController
@RequestMapping("/api/v1/browser/saved-logins")
@RequiredArgsConstructor
public class SavedLoginController {

    private final SavedLogins savedLogins;
    private final CurrentUserProvider currentUser;


    @GetMapping
    public ListView list() {
        return ListView.of(savedLogins.list(currentUser.require().id()));
    }


    /** 본문 {@code {enabled}} 로 그 사이트의 「저장과 자동 다시 로그인」 스위치를 바꾼다. */
    @PatchMapping("/{site}")
    public ListView setEnabled(@PathVariable String site, @RequestBody(required = false) EnabledRequest body) {
        Long userId = currentUser.require().id();
        if (body == null || body.enabled() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "enabled is required");
        }
        savedLogins.setEnabled(userId, site, body.enabled());
        return ListView.of(savedLogins.list(userId));
    }


    /** 그 사이트의 아이디와 비밀번호를 지운다. 스위치와 기록은 남는다. */
    @DeleteMapping("/{site}")
    public ListView delete(@PathVariable String site) {
        Long userId = currentUser.require().id();
        savedLogins.delete(userId, site);
        return ListView.of(savedLogins.list(userId));
    }
}
