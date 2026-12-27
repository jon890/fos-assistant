package com.bifos.assistant.browser.simpleauth.presentation;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.simpleauth.application.SavedIdentities;
import com.bifos.assistant.browser.simpleauth.application.dto.MyIdentityView;
import com.bifos.assistant.browser.simpleauth.presentation.dto.MyIdentitySwitchRequest;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Arrays;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 「내 프로필」 의 본인 정보 API 다. 요청자 자신의 한 벌만 다룬다. 계약은 {@code contracts/control-plane/platform/identity.yaml} 이 갖는다. 고치는 본문은 바이트로만 읽고 로그와
 * 오류에 넣지 않는다.
 */
@RestController
@RequestMapping("/api/v1/me/identity")
@RequiredArgsConstructor
public class MyIdentityController {

    /** 고치는 본문의 바이트 상한이다. 여섯 칸의 상한과 JSON 의 이스케이프를 담는다. */
    private static final int MAX_BODY = 8 * 1024;

    private final SavedIdentities identities;
    private final CurrentUserProvider currentUser;


    @GetMapping
    public MyIdentityView read() {
        return identities.view(currentUser.require().id());
    }


    /** 온 칸만 바꾼다. 하나라도 모양이 다르면 아무 칸도 바꾸지 않는다. */
    @PatchMapping
    public MyIdentityView change(@RequestBody(required = false) byte[] body) {
        Long userId = currentUser.require().id();
        if (body == null || body.length == 0 || body.length > MAX_BODY) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "identity body is invalid");
        }
        try {
            identities.edit(userId, SimpleAuthValues.read(body));
        } finally {
            Arrays.fill(body, (byte)0);
        }
        return identities.view(userId);
    }


    @PutMapping("/enabled")
    public MyIdentityView change(@RequestBody MyIdentitySwitchRequest request) {
        Long userId = currentUser.require().id();
        if (request.enabled() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "enabled is required");
        }
        identities.setEnabled(userId, request.enabled());
        return identities.view(userId);
    }


    /** 값을 지운다. 스위치와 사이트의 로그인 상태는 그대로다. */
    @DeleteMapping
    public MyIdentityView delete() {
        Long userId = currentUser.require().id();
        identities.delete(userId);
        return identities.view(userId);
    }
}
