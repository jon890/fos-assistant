package com.bifos.assistant.memory.domain.entity;

import com.bifos.assistant.memory.domain.type.MemoryScope;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 기억 줄의 벡터 칸만 매핑한다. {@link Memory} 에 두면 기억을 읽을 때마다 항목마다 몇 KiB 인 벡터를 함께 읽는다.
 *
 * <p>벡터 세 칸은 함께 채우고 함께 비운다. 임베딩 대상에서 빠진 항목의 벡터는 채우는 작업이 다음 주기에 비운다.
 *
 * <p>객체로 읽거나 저장하지 않고 {@code MemoryEmbeddingRepository} 의 쿼리에서만 쓴다. 줄을 넣고 지우는 것은 {@link Memory} 다.
 */
@Entity
@Table(name = "memory")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MemoryEmbedding {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, insertable = false, updatable = false)
    private MemoryScope scope;

    @Column(name = "embedding_model", length = 128, insertable = false, updatable = false)
    private String model;

    /**
     * 모델 이름과 임베딩한 제목, 본문을 주인의 데이터 key 에서 뽑은 key 로 낸 HMAC-SHA256 이다. KEK 가 없는 설치는 SHA-256 이다. 지금 글과 지금 모델로 낸 지문과 다르면
     * 낡은 벡터라 조립이 쓰지 않는다.
     */
    @Column(name = "embedding_fingerprint", columnDefinition = "BINARY(32)", insertable = false, updatable = false)
    private byte[] fingerprint;

    /** float32 를 little-endian 으로 이어 붙인 값이다. 차원은 길이를 4로 나눈 값이다. */
    @Column(name = "embedding_vector", columnDefinition = "BLOB", insertable = false, updatable = false)
    private byte[] vector;
}
