package com.bifos.assistant.testsupport;

import com.bifos.assistant.browser.domain.BrowserProfileStore;
import java.time.LocalDate;

/** 디렉터리를 만들거나 지우지 않는 프로필 저장소다. 테스트가 보려는 메서드만 익명 클래스로 덮어쓴다. */
public class NoopBrowserProfileStore implements BrowserProfileStore {

    @Override
    public void ensure(String profileKey) {
        // 디렉터리를 만들지 않는다
    }


    @Override
    public void delete(String profileKey) {
        // 디렉터리를 지우지 않는다
    }


    @Override
    public void writeServiceKey(String profileKey, String keyLine) {
        // 열쇠 파일을 쓰지 않는다
    }


    @Override
    public void deleteServiceKey(String profileKey) {
        // 열쇠 파일을 지우지 않는다
    }


    @Override
    public int pruneServiceLogs(String profileKey, LocalDate todayUtc) {
        return 0;
    }


    @Override
    public void keepServiceLogs(String profileKey, Long userId) {
        // 동작 기록을 옮기지 않는다
    }


    @Override
    public void pruneKeptLogs(LocalDate todayUtc) {
        // 보관한 기록을 지우지 않는다
    }


    @Override
    public void deleteKeptLogs(Long userId) {
        // 보관한 기록을 지우지 않는다
    }
}
