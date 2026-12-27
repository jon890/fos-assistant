package com.bifos.assistant.browser.domain;

import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import java.util.List;

/** 브라우저 서비스의 창 단위 동작이다. 응답을 확인할 수 없으면 빈 목록과 구분해 예외를 던진다. */
public interface BrowserWindowLink {

    /** 임시 탭을 제외한 모든 창과 연 창 관계다. */
    List<BrowserWindow> windows(Target target);


    /** 그 주소였던 창을 닫는다. 이미 사라졌으면 거짓이다. */
    boolean close(Target target, String id, String urlHash);


    /** 현재 창을 비운다. 창이 없으면 만들지 않는다. */
    void blank(Target target);


    /** 그 창의 카드용 그림이다. 화면 사진과 같은 보호 규칙을 적용한다. */
    byte[] frame(Target target, String id);
}
