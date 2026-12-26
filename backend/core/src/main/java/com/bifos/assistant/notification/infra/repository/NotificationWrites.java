package com.bifos.assistant.notification.infra.repository;

import java.util.List;

/** JpaRepository 의 모든 저장 경로에서 새 알림의 제목과 본문이 평문으로 쓰이지 않게 한다. */
public interface NotificationWrites<T> {
    <S extends T> S save(S notification);


    <S extends T> S saveAndFlush(S notification);


    <S extends T> List<S> saveAll(Iterable<S> notifications);


    <S extends T> List<S> saveAllAndFlush(Iterable<S> notifications);
}
