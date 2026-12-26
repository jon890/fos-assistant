package com.bifos.assistant.browser.login.domain;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import tools.jackson.databind.JsonNode;

/**
 * 받은 단계와 칸의 답을 같은 사용자의 같은 화면을 볼 다음 판단에 한 번 넘긴다. 메모리에만 두고, 꺼내면 지운다. 다시 판단하라고 할 때 같은 답을 되풀이하지 않게 하려는
 * 것이다. 주소, 문서가 열린 때, 글과 칸이 그 번호까지 모두 같은 화면에만 넘긴다. 답은 번호로 칸을 가리키므로 번호가 밀린 화면에
 * 쓰면 다른 칸을 가리킨다. 비서가 로그인을 요청했는지({@code loginRequested})도 같아야 한다. 그 밖의
 * 맥락이 답을 나눠 써도 되는지는 부르는 쪽이 정한다.
 */
public final class JudgeHandover {

    /** 카드는 도구가 답한 뒤 바로 뜬다. 웹을 늦게 연 카드는 새로 묻는다. */
    private static final Duration KEPT_FOR = Duration.ofMinutes(2);

    private final Map<Key, Left> answers = new ConcurrentHashMap<>();


    private record Key(Long userId, boolean loginRequested, String fingerprint) {
    }

    private record Left(JsonNode answer, LoginScreenDigest digest, long at) {

        private boolean old() {
            return System.nanoTime() - at > KEPT_FOR.toNanos();
        }


        /** 지문은 요소 번호를 담지 않는다. 보이지 않는 요소가 끼어들면 지문이 같아도 번호가 밀린다. */
        private boolean numbered(LoginScreenDigest now) {
            return digest.texts().equals(now.texts()) && digest.elements().equals(now.elements());
        }
    }


    /** 그 화면의 답을 남긴다. 오래된 답은 함께 지운다. {@code digest} 는 넣은 값을 가린 요약이다. */
    public void keep(Long userId, boolean loginRequested, LoginScreenDigest digest, JsonNode answer) {
        answers.values().removeIf(Left::old);
        answers.put(new Key(userId, loginRequested, digest.fingerprint()), new Left(answer, digest, System.nanoTime()));
    }


    /** 그 화면에 남긴 답을 꺼내고 지운다. 없거나 오래됐으면 빈 값이다. */
    public Optional<JsonNode> take(Long userId, boolean loginRequested, LoginScreenDigest digest) {
        return Optional.ofNullable(answers.remove(new Key(userId, loginRequested, digest.fingerprint()))).filter(left -> !left.old() && left.numbered(digest)).map(Left::answer);
    }
}
