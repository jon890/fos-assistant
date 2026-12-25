package com.bifos.assistant.browser.domain;

import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import java.util.Optional;

/** 브라우저가 받은 파일을 넘겨받는 동작이다. 응답을 확인할 수 없으면 파일이 없는 것과 구분해 예외를 던진다. */
public interface BrowserFileLink {

    /** 가장 최근에 받은 파일이다. 받는 중이면 잠깐 기다린다. */
    Latest latest(Target target);


    /** 파일 전체를 읽는다. 이름과 크기는 {@link #latest} 가 답한 것과 같아야 한다. */
    byte[] read(Target target, ReceivedFile file);


    /** 브라우저 쪽의 임시 파일을 지운다. 이미 없으면 그대로 끝난다. */
    void remove(Target target, ReceivedFile file);


    /**
     * @param file 다 받은 파일. 없으면 빈 값
     * @param downloading 아직 받는 중인 파일이 있는가
     * @param remaining 이 파일 말고 남은 파일 수
     */
    record Latest(Optional<ReceivedFile> file, boolean downloading, int remaining) {
    }

    /** 받은 파일의 정보다. 이름에 개인 정보가 들 수 있어 로그에 남기지 않는다. */
    record ReceivedFile(String id, String name, long size) {

        @Override
        public String toString() {
            return "ReceivedFile[size=" + size + "]";
        }
    }
}
