package com.bifos.assistant.browser.login.presentation;

import com.bifos.assistant.browser.simpleauth.application.SavedIdentities;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.dto.SavedLoginList;
import com.bifos.assistant.browser.login.domain.type.SavedLoginKind;
import com.bifos.assistant.browser.loginguide.application.SavedLoginGuides;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * 「외부 서비스 연결」 화면의 「저장한 로그인」 경로다. 계약은 docs/features/browser/in-chat-login/design.md 의 「PR2 목록 API」 가 갖는다.
 *
 * <p>요청자는 웹 토큰의 사용자이고 주소의 사이트는 그 사용자의 줄에서만 찾는다. 남의 사이트는 없는 것과 같은 404 다. 기능이 꺼져도 목록,
 * 스위치, 지우기는 된다(스펙 DECISION24). 바꾼 뒤에는 새 목록을 돌려준다.
 */
@RestController
@RequestMapping("/api/v1/browser/saved-logins")
@RequiredArgsConstructor
public class SavedLoginController {

    private final SavedLogins savedLogins;
    private final SavedIdentities identities;
    private final SavedLoginGuides guides;
    private final CurrentUserProvider currentUser;


    /**
     * 저장한 로그인 줄에 간편인증 줄({@code kind: SIMPLE_AUTH})을 더한 목록이다(chat-service-connection 설계 「PR8 본인 정보 저장」). 줄마다 펼쳤을 때 보일
     * 설명({@code guide})이 있다(connection-guide 설계).
     */
    @GetMapping
    public SavedLoginList list() {
        return listOf(currentUser.require().id());
    }


    private SavedLoginList listOf(Long userId) {
        return guides.attach(userId, identities.listed(userId, savedLogins.list(userId)));
    }


    /**
     * 본문 {@code {enabled?, method?}} 가운데 온 것만 바꾼다. {@code enabled} 는 「저장과 자동 다시 로그인」 스위치, {@code method} 는 로그인 방식의
     * 단추 글이나 {@code "SITE"}, 지우기면 {@code null} 이다(설계 「PR7 로그인 방식 저장」 의 목록 API). 둘 다 없거나 모양이 틀리면 400 이다.
     * 쿼리 {@code kind} 는 바꿀 줄의 종류이고 없으면 로그인 줄이다. 간편인증 줄은 {@code enabled} 만 받는다.
     */
    @PatchMapping("/{site}")
    public SavedLoginList change(@PathVariable String site, @RequestParam(defaultValue = "LOGIN") SavedLoginKind kind,
        @RequestBody(required = false) JsonNode body) {
        Long userId = currentUser.require().id();
        JsonNode enabled = body == null || !body.isObject() ? null : body.get("enabled");
        JsonNode method = body == null || !body.isObject() ? null : body.get("method");
        if ((enabled == null && method == null) || (enabled != null && !enabled.isBoolean())
            || (method != null && !method.isNull() && !method.isString()) || (method != null && kind != SavedLoginKind.LOGIN)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "enabled or method is required");
        }
        if (enabled != null) {
            savedLogins.setEnabled(userId, kind, site, enabled.booleanValue());
        }
        if (method != null) {
            savedLogins.setMethod(userId, site, method.isNull() ? null : method.asString());
        }
        return listOf(userId);
    }


    /** 그 사이트의 저장값과 로그인 방식을 지우고 브라우저의 쿠키를 지운다. 스위치와 기록은 남는다. 쿼리 {@code kind} 가 없으면 로그인 줄이다. */
    @DeleteMapping("/{site}")
    public SavedLoginList delete(@PathVariable String site, @RequestParam(defaultValue = "LOGIN") SavedLoginKind kind) {
        Long userId = currentUser.require().id();
        savedLogins.delete(userId, kind, site);
        return listOf(userId);
    }
}
