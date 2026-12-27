package com.bifos.assistant.browser.domain;

/**
 * 사용자 브라우저의 프로필 디렉터리다. 로그인 세션은 이 디렉터리에만 남는다.
 *
 * <p>키가 소문자 16진수 64자리가 아니면 {@link IllegalArgumentException} 으로 거절한다.
 */
public interface BrowserProfileStore {

    /** 없으면 주인만 읽고 쓰는 디렉터리를 만든다. 브라우저 설정 파일이 없으면 이전 세션을 이어서 여는 설정을 써 둔다. */
    void ensure(String profileKey);


    /** 링크를 따라가지 않고 디렉터리를 통째로 지운다. 없으면 아무것도 하지 않는다. */
    void delete(String profileKey);


    /**
     * 브라우저 서비스의 열쇠 파일을 새로 쓴다. 폴더와 파일은 주인만 읽고 쓴다. 남은 파일은 링크를 따라가지 않고 지운 뒤 쓴다.
     *
     * @param keyLine 파일에 쓸 한 줄. 로그와 예외 메시지에 넣지 않는다
     * @throws IllegalStateException 서비스 폴더가 링크일 때
     */
    void writeServiceKey(String profileKey, String keyLine);


    /** 남은 열쇠 파일을 링크를 따라가지 않고 지운다. 없으면 아무것도 하지 않고, 지우지 못해도 던지지 않는다. */
    void deleteServiceKey(String profileKey);
}
