package com.bifos.assistant.browser.simpleauth.domain.type;

import java.util.Arrays;
import java.util.Optional;

/** 사용자가 프로필에서 고른 성별이다. 주민등록번호 뒷자리의 첫 숫자에서 짐작하지 않고, 두 값이 어긋나도 고치지 않는다. */
public enum IdentityGender {
    MALE,
    FEMALE;


    /** 그 이름의 성별이다. 모르는 이름이면 빈 값이다. */
    public static Optional<IdentityGender> fromName(String name) {
        return Arrays.stream(values()).filter(gender -> gender.name().equals(name)).findFirst();
    }
}
