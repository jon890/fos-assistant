package com.bifos.assistant.browser.domain;

import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import java.util.Optional;
import java.util.UUID;

/**
 * 브라우저가 받은 파일을 넘겨받고, 사이트에 올릴 파일의 사본을 브라우저로 보내는 동작이다. 응답을 확인할 수 없으면 파일이 없는 것과 구분해 예외를 던진다. 이 동작이 없는 브라우저면 {@link Unsupported} 다.
 *
 * <p>모든 동작은 {@link Target#conversationId} 의 대화가 받았거나 올릴 파일만 다룬다. 대화 번호가 없으면 예외를 던진다.
 */
public interface BrowserFileLink {

    sealed interface Reply<T> {
    }

    /** @param value 지우기에는 없다 */
    record Done<T>(T value) implements Reply<T> {
    }

    /** 이 브라우저는 받은 파일을 넘겨주지 않는다. 동작을 시작하지 않았다. */
    record Unsupported<T>() implements Reply<T> {
    }


    /** 가장 최근에 받은 파일이다. 받는 중이거나 앞서 받은 파일뿐이면 새 파일을 잠깐 기다린다. */
    Reply<Latest> latest(Target target);


    /** 이름으로 고른 파일이다. 새 파일을 기다리지 않는다. 그 이름의 파일이 없으면 파일이 없는 답이다. */
    Reply<Latest> named(Target target, String name);


    /** 파일 전체를 읽는다. 이름과 크기는 {@link #latest} 가 답한 것과 같아야 한다. */
    Reply<byte[]> read(Target target, ReceivedFile file);


    /** 브라우저 쪽의 임시 파일을 지운다. 이미 없으면 그대로 끝난다. */
    Reply<Void> remove(Target target, ReceivedFile file);


    /** 올릴 파일의 사본을 보낸다. 그 대화의 조작이 {@link UploadFile#id} 로 가리켜 화면의 파일 칸에 넣는다. 사본은 브라우저 쪽이 지운다. */
    Reply<Void> put(Target target, UploadFile file);


    /**
     * @param file 다 받은 파일. 없으면 빈 값
     * @param downloading 아직 받는 중인 파일이 있는가
     * @param remaining 이 파일 말고 그 대화에 남은 파일 수
     * @param others 다른 대화가 받았거나 어느 대화가 받았는지 모르는 파일 수. 이름은 알려 주지 않는다
     */
    record Latest(Optional<ReceivedFile> file, boolean downloading, int remaining, int others) {

        /** 받은 파일이 없는 답이다. */
        public static Latest none() {
            return new Latest(Optional.empty(), false, 0, 0);
        }
    }

    /**
     * 받은 파일의 정보다. 이름에 개인 정보가 들 수 있어 로그에 남기지 않는다.
     *
     * @param secondsAgo 받은 지 몇 초가 지났는가
     * @param earlier 비서의 마지막 조작보다 먼저 받았거나 오래된 파일인가. 다른 부탁으로 받은 문서일 수 있다
     */
    record ReceivedFile(String id, String name, long size, long secondsAgo, boolean earlier) {

        @Override
        public String toString() {
            return "ReceivedFile[size=" + size + "]";
        }
    }

    /**
     * 사이트에 올릴 파일 하나다. 이름과 내용은 로그에 남기지 않는다.
     *
     * @param id 브라우저 쪽 사본의 번호. 부를 때마다 새로 정한다
     * @param name 사이트가 받을 파일 이름
     * @param type 사이트가 받을 형식. 파일 칸의 {@code accept} 도 이 값으로 본다
     */
    record UploadFile(String id, String name, String type, byte[] body) {

        public static UploadFile of(String name, String type, byte[] body) {
            return new UploadFile(UUID.randomUUID().toString().replace("-", ""), name, type, body);
        }


        @Override
        public String toString() {
            return "UploadFile[size=" + body.length + "]";
        }
    }
}
