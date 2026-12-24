package com.bifos.assistant.browser.domain;

import java.time.LocalDate;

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


    /**
     * 프로필 안의 서비스 동작 기록을 프로필 밖의 사용자별 보관 자리로 옮긴다. 프로필을 지우기 전에 부른다. 이미 옮긴 파일은 다시 옮기지 않는다.
     *
     * @throws java.io.UncheckedIOException 옮기지 못했다. 원본은 남는다
     */
    void keepServiceLogs(String profileKey, Long userId);


    /** 보관 자리에서 보관 기간이 지난 동작 기록을 지운다. */
    void pruneKeptLogs(LocalDate todayUtc);


    /** 그 사용자의 보관한 동작 기록을 모두 지운다. */
    void deleteKeptLogs(Long userId);


    /**
     * 이름의 날짜가 보관 기간을 지난 서비스 동작 기록 파일을 지운다. 서비스 폴더나 기록 폴더가 링크이면 건드리지 않는다.
     *
     * @param todayUtc 오늘의 UTC 날짜
     * @return 지운 파일 수
     */
    int pruneServiceLogs(String profileKey, LocalDate todayUtc);
}
