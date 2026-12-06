package com.bifos.assistant.notification.infra;

import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.domain.NotificationContentOpener;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 알림의 제목과 본문을 저장할 때 받는 사람의 데이터 key 로 암호화하고 읽을 때 푼다(ADR-20261008 / data-encryption).
 *
 * <p>AAD 는 {@code notification:<알림 번호>:title:user:<받는 사람>} 과 {@code notification:<알림 번호>:body:user:<받는 사람>}
 * 이다. 데이터베이스에서 암호문을 다른 줄이나 다른 칸으로 옮기거나 받는 사람을 바꾸면 풀리지 않고 {@link Notification#UNREADABLE_CONTENT}
 * 가 보인다. 두 칸은 같은 데이터 key 를 쓰고 key 칸 하나({@code content_key_id})를 같이 쓴다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class NotificationContents implements NotificationContentOpener {

    private static final String TITLE = "title";
    private static final String BODY = "body";

    private final TextCipher cipher;


    /** 새 글을 암호화해 저장하는가. 거짓이면 평문으로 저장한다 */
    public boolean sealing() {
        return cipher.enabled();
    }


    /**
     * 줄 번호가 있는 알림의 제목과 본문을 암호화해 적는다. 그 칸에 지금 들어 있는 평문이 대상이다.
     *
     * <p>암호화가 꺼져 있으면 아무것도 하지 않는다.
     */
    public void seal(Notification notification) {
        if (!cipher.enabled()) {
            return;
        }
        Long owner = notification.userId();
        SealedText title = cipher.seal(owner, aad(notification, TITLE), notification.title())
            .orElseThrow(() -> new IllegalStateException("notification encryption is not enabled"));
        SealedText body = cipher.seal(owner, aad(notification, BODY), notification.body())
            .orElseThrow(() -> new IllegalStateException("notification encryption is not enabled"));
        notification.sealContent(title.content(), body.content(), title.keyId());
    }


    /** 방금 적은 암호문이 그 평문으로 풀리는지 본다. 이미 있는 줄을 암호화하는 배치가 옛 글을 잃지 않게 한다. */
    public boolean opensTo(Notification notification, String title, String body) {
        return openStored(notification, TITLE, notification.storedTitle()).filter(title::equals).isPresent()
            && openStored(notification, BODY, notification.storedBody()).filter(body::equals).isPresent();
    }


    /**
     * 암호문 제목과 본문을 풀어 평문과 빈 key 칸으로 되돌린다. 옛 버전으로 내리기 전의 풀기 배치만 쓴다.
     *
     * @return 하나라도 풀지 못하면 거짓이고 줄은 그대로다
     */
    public boolean unseal(Notification notification) {
        Optional<String> title = openStored(notification, TITLE, notification.storedTitle());
        Optional<String> body = openStored(notification, BODY, notification.storedBody());
        if (title.isEmpty() || body.isEmpty()) {
            return false;
        }
        notification.unsealContent(title.get(), body.get());
        return true;
    }


    @Override
    public String openTitle(Notification notification) {
        return open(notification, TITLE, notification.storedTitle());
    }


    @Override
    public String openBody(Notification notification) {
        return open(notification, BODY, notification.storedBody());
    }


    private String open(Notification notification, String field, String sealed) {
        return openStored(notification, field, sealed)
            .orElseGet(() -> {
                log.warn("알림 글을 풀지 못했다 notificationId={} field={}", notification.id(), field);
                return Notification.UNREADABLE_CONTENT;
            });
    }


    private Optional<String> openStored(Notification notification, String field, String sealed) {
        return cipher.open(notification.contentKeyId(), notification.userId(), aad(notification, field), sealed);
    }


    private static String aad(Notification notification, String field) {
        return "notification:" + notification.id() + ":" + field + ":user:" + notification.userId();
    }
}
