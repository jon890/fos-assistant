package com.bifos.assistant.browser.simpleauth.application.dto;

import com.bifos.assistant.browser.simpleauth.domain.type.IdentityKind;
import java.time.Instant;
import java.util.List;

/**
 * 「내 프로필」 의 본인 정보 카드다. 생년월일, 성별, 성별 숫자, 통신사는 저장됐다는 것만 알린다.
 *
 * @param available 저장하고 꺼내 쓸 수 있는가
 * @param name 이름. 저장하지 않았거나 풀지 못했으면 빈 글이다
 * @param phoneLast4 휴대폰 번호의 뒤 네 자리
 * @param app 마지막으로 쓴 인증 앱의 화면 이름
 * @param saved 값이 저장된 칸. 풀지 못했으면 빈 목록이다
 * @param savedAt 값을 마지막으로 저장한 때. 저장한 값이 없으면 null 이다
 */
public record MyIdentityView(boolean available, boolean enabled, String name, String phoneLast4, String app, List<IdentityKind> saved, Instant savedAt,
    Instant lastUsedAt) {

    public MyIdentityView {
        saved = List.copyOf(saved);
    }


    @Override
    public String toString() {
        return "MyIdentityView[값 숨김]";
    }
}
