package com.bifos.assistant.browser.login.domain;

import java.util.List;

/** 기존 로그인 탭의 최상위 문서에서 읽은 이름과 그림 주소다. 공개 확인을 마치기 전에는 표시하지 않는다. */
public record SiteDisplayCandidate(String name, List<String> iconUrls) {
    public SiteDisplayCandidate {
        iconUrls = List.copyOf(iconUrls);
    }
}
