package com.bifos.assistant.crypto.domain.entity;

import com.bifos.assistant.shared.domain.CreatedAtEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import com.bifos.assistant.crypto.domain.KeyOwner;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 사용자 한 명이나 그룹 하나의 데이터 key(DEK)를 KEK 로 감싼 것이다(ADR-20261008 / data-encryption).
 *
 * <p>주인마다 한 줄이다. {@code userId} 와 {@code groupId} 가운데 하나만 찬다. 그룹 줄은 그룹 기억을 암호화한다
 * (ADR-20261103 / memory-encryption). 원문 key 는 저장하지 않는다. KEK 를 바꾸면 이 줄만 새 KEK 로 다시 감싼다. 본문은 다시 쓰지 않는다.
 * 이 줄을 지우면 그 사용자의 암호문은 누구도 풀지 못한다. 사용자 정리가 마지막에 이 줄을 지워 본문을 없애므로, 본문 칸 쪽은 이 줄에 외래 키를 두지 않는다.
 */
@Entity
@Table(name = "user_data_key")
@Accessors(fluent = true)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserDataKey extends CreatedAtEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 외래 키를 두지 않는다. 대화와 실행도 사용자에 외래 키가 없어, 메시지 저장이 이 표 때문에 실패하지 않게 한다. */
    @Column(name = "user_id", unique = true)
    private Long userId;

    /** 사용자 정리는 이 줄을 건드리지 않는다. 그룹을 지우는 흐름이 생기면 함께 지운다. */
    @Column(name = "group_id", unique = true)
    private Long groupId;

    @Column(name = "kek_id", nullable = false, length = 32)
    private String kekId;

    /** {@code v1.<IV>.<감싼 key 와 태그>} */
    @Column(name = "wrapped_key", nullable = false, length = 255)
    private String wrappedKey;

    /** 마지막으로 다른 KEK 로 다시 감싼 시각. 만든 뒤 한 번도 바꾸지 않았으면 비어 있다 */
    @Column(name = "rewrapped_at")
    private Instant rewrappedAt;


    private UserDataKey(KeyOwner owner, String kekId, String wrappedKey) {
        this.userId = owner.group() ? null : owner.id();
        this.groupId = owner.group() ? owner.id() : null;
        this.kekId = kekId;
        this.wrappedKey = wrappedKey;
    }


    public static UserDataKey wrapped(Long userId, String kekId, String wrappedKey) {
        return wrapped(KeyOwner.user(userId), kekId, wrappedKey);
    }


    public static UserDataKey wrapped(KeyOwner owner, String kekId, String wrappedKey) {
        return new UserDataKey(owner, kekId, wrappedKey);
    }


    /** 감싸기 AAD. 감싼 key 를 다른 사용자의 줄로 옮기면 풀리지 않는다 */
    public static byte[] wrapBinding(Long userId) {
        return KeyOwner.user(userId).wrapBinding();
    }


    /** 이 줄의 주인이다 */
    public KeyOwner owner() {
        return groupId != null ? KeyOwner.group(groupId) : KeyOwner.user(userId);
    }


    public void rewrap(String kekId, String wrappedKey, Instant now) {
        this.kekId = kekId;
        this.wrappedKey = wrappedKey;
        this.rewrappedAt = now;
    }
}
