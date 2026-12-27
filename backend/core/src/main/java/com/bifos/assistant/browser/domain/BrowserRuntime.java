package com.bifos.assistant.browser.domain;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * 브라우저 컨테이너를 만들고 켜고 멈추고 지운다. 구현은 브라우저 전용 Docker socket proxy 를 부른다.
 *
 * <p>실패하면 런타임 예외를 던진다. 예외 메시지에 proxy 의 응답 본문을 싣지 않는다. proxy 에 닿지 못했거나 답을 받지 못하면
 * {@code BROWSER_UNAVAILABLE} 이고, 그때 변경 호출은 이미 처리됐을 수 있다. 켜진 수가 상한에 이르렀거나 메모리가 모자라 만들기나 켜기를 거절했으면
 * {@code BROWSER_CAPACITY} 다.
 */
public interface BrowserRuntime {

    /** 그 프로필로 컨테이너를 만든다. 켜지는 않는다. */
    BrowserRef create(String profileKey);


    void start(BrowserRef browser);


    /** 멈춘다. 이미 멈췄거나 없어도 성공이다. */
    void stop(BrowserRef browser);


    /** 지운다. 없어도 성공이다. */
    void remove(BrowserRef browser);


    /**
     * 화면 동작이 그 브라우저를 부를 길을 새로 물어 찾아 둔다. 뒤이은 화면 동작은 찾아 둔 길만 쓴다. 서비스에는 묻지 않는다.
     *
     * @return 찾았으면 참. 컨테이너가 없거나 브라우저 망의 주소가 없으면 거짓이고 찾아 둔 길도 지운다
     */
    boolean locate(BrowserRef browser);


    /** 그 컨테이너를 만들 때 쓴 이미지 태그다. 컨테이너가 없거나 읽지 못하면 비어 있다. */
    Optional<String> image(BrowserRef browser);


    /** 그 컨테이너가 끝났으면 종료 코드다. 돌고 있거나 없으면 비어 있다. */
    OptionalInt exitCode(BrowserRef browser);


    /** 브라우저 라벨이 붙은 컨테이너를 꺼진 것까지 모두 돌려준다. */
    List<RuntimeContainer> list();
}
