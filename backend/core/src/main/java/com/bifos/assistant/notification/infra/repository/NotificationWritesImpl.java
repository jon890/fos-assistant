package com.bifos.assistant.notification.infra.repository;

import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.infra.NotificationContents;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;

/**
 * 새 알림은 제목과 본문을 빈 글로 넣은 뒤 줄 번호로 AAD 를 만들어 같은 트랜잭션에서 암호문을 적는다(ADR-20261008 /
 * data-encryption). 암호화가 꺼져 있으면 평문으로 넣는다. 이미 있는 알림은 합치기만 한다. 알림은 만든 뒤 읽은 시각만 바뀐다.
 */
@RequiredArgsConstructor
public class NotificationWritesImpl implements NotificationWrites<Notification> {

    private final EntityManager entityManager;
    private final NotificationContents contents;


    @Override
    public <S extends Notification> S save(S notification) {
        if (notification.id() != null) {
            return entityManager.merge(notification);
        }
        if (!contents.sealing() || notification.contentKeyId() != null) {
            entityManager.persist(notification);
            return notification;
        }
        notification.detachPlainForSealing();
        entityManager.persist(notification);
        if (notification.id() == null) {
            entityManager.flush();
        }
        contents.seal(notification);
        return notification;
    }


    @Override
    public <S extends Notification> S saveAndFlush(S notification) {
        S saved = save(notification);
        entityManager.flush();
        return saved;
    }


    @Override
    public <S extends Notification> List<S> saveAll(Iterable<S> notifications) {
        List<S> saved = new ArrayList<>();
        notifications.forEach(notification -> saved.add(save(notification)));
        return saved;
    }


    @Override
    public <S extends Notification> List<S> saveAllAndFlush(Iterable<S> notifications) {
        List<S> saved = saveAll(notifications);
        entityManager.flush();
        return saved;
    }
}
