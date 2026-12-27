package com.bifos.assistant.crypto.domain.entity;

import com.bifos.assistant.crypto.domain.ServerSecretMetaConverter;
import com.bifos.assistant.shared.domain.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.util.Map;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.springframework.data.domain.Persistable;

/**
 * 서버 비밀값 한 줄이다(ADR-20261120 / server-secret).
 *
 * <p>값은 데이터 key 없이 KEK 로 바로 감싼 암호문이다. 값을 지워도 줄은 남긴다. 줄이 있다는 것이 「옛 설정 가져오기를 이미 했다」 는 표지다.
 */
@Entity
@Table(name = "server_secret")
@Accessors(fluent = true)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ServerSecret extends AuditedEntity implements Persistable<String> {

    @Id
    /** 쓰는 기능이 정한다. {@code browser_gateway} 는 없어진 브라우저 중계의 줄이라 읽지 않는다. */
    @Column(name = "name", nullable = false, length = 160)
    private String name;

    @Column(name = "kek_id", length = 32)
    private String kekId;

    /** {@code v1.<IV>.<암호문과 태그>}. 값이 비었으면 null */
    @Column(name = "sealed_value", length = 4096)
    private String sealedValue;

    @Column(name = "prefix", length = 16)
    private String prefix;

    /** 비밀이 아닌 부가 값이다. 원문이나 앞부분을 넣지 않는다. 없으면 비어 있다. */
    @Convert(converter = ServerSecretMetaConverter.class)
    @Column(name = "meta_json", columnDefinition = "TEXT")
    private Map<String, String> meta = Map.of();

    /** 바꾼 사용자 번호다. 기동 때 옛 설정에서 가져온 값이면 null 이다. 외래 키는 없다. */
    @Column(name = "updated_by")
    private Long updatedBy;

    @Transient
    private boolean persisted;


    private ServerSecret(String name) {
        this.name = name;
    }


    public static ServerSecret named(String name) {
        return new ServerSecret(name);
    }


    /** 값을 감싼 채로 둔다 */
    public void seal(String kekId, String sealedValue, String prefix, Map<String, String> meta, Long updatedBy) {
        this.kekId = kekId;
        this.sealedValue = sealedValue;
        this.prefix = prefix;
        this.meta = meta == null ? Map.of() : meta;
        this.updatedBy = updatedBy;
    }


    /** 값을 비운다. 부가 값도 함께 비운다 */
    public void clear(Long updatedBy) {
        seal(null, null, null, Map.of(), updatedBy);
    }


    public boolean set() {
        return sealedValue != null;
    }


    @Override
    public String getId() {
        return name();
    }


    @Override
    public boolean isNew() {
        return !persisted;
    }


    @PostLoad
    @PostPersist
    void markPersisted() {
        persisted = true;
    }
}
