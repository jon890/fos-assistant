package com.bifos.assistant.people.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 허용 목록이 비었을 때 기동하며 한 번 넣을 첫 사람이다.
 *
 * <p>셋이 모두 있어야 넣는다. 허용 목록에 한 사람이라도 있으면 값이 있어도 보지 않는다. 그룹의 첫 로그인 사용자가
 * {@code ADMIN} 이 되므로, 빈 목록에 넣은 이 사람이 첫 관리자가 된다.
 *
 * @param email 첫 관리자의 메일 주소. 로그에 남기지 않는다
 * @param displayName 관리 화면에 보이는 이름
 * @param hermesProfile 이 사람의 기본 profile 이름
 */
@Validated
@ConfigurationProperties(prefix = "assistant.first-admin")
public record FirstAdminProperties(String email, String displayName, String hermesProfile) {

    public FirstAdminProperties {
        email = blankToNull(email);
        displayName = blankToNull(displayName);
        hermesProfile = blankToNull(hermesProfile);
    }


    /** 셋 모두 비었는가. */
    public boolean isEmpty() {
        return email == null && displayName == null && hermesProfile == null;
    }


    /** 셋 모두 있는가. */
    public boolean isComplete() {
        return email != null && displayName != null && hermesProfile != null;
    }


    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
