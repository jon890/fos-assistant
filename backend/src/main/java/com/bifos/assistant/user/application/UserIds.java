package com.bifos.assistant.user.application;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.infra.AppUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 메일 주소로 사용자 번호를 찾는다. */
@Service
@RequiredArgsConstructor
public class UserIds {
    private final AppUserRepository users;


    /** 그 메일의 사용자 번호다. 없으면 VALIDATION_FAILED 다. */
    public Long idByEmail(String email) {
        return users.findByEmail(email)
            .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "no such user"))
            .id();
    }
}
