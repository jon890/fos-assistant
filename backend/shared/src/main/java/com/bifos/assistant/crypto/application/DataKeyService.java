package com.bifos.assistant.crypto.application;

import com.bifos.assistant.crypto.domain.AesGcm;
import com.bifos.assistant.crypto.domain.BinaryCipher;
import com.bifos.assistant.crypto.domain.DataKey;
import com.bifos.assistant.crypto.domain.KeyEncryptionKeys;
import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.crypto.domain.entity.UserDataKey;
import com.bifos.assistant.crypto.config.DataEncryptionProperties;
import com.bifos.assistant.crypto.infra.repository.UserDataKeyRepository;
import com.bifos.assistant.shared.purge.UserPurgeKeys;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 사용자별 데이터 key 로 본문을 암호화하고 푼다(ADR-20261008 / data-encryption).
 *
 * <p>데이터 key 는 주인(사용자나 그룹)마다 하나이고 KEK 로 감싸 {@code user_data_key} 에 둔다. 그룹 key 는 그룹 기억이 쓴다
 * (ADR-20261103 / memory-encryption). 푼 key 는 정한 수명과 개수 안에서 메모리에
 * 둔다. 그래서 같은 사용자의 본문을 여러 개 풀 때 KEK 풀기는 처음 한 번만 돈다.
 *
 * <p>글({@link TextCipher})과 바이트({@link BinaryCipher})는 같은 key 와 같은 모양을 쓴다. 글은 UTF-8 바이트로 바꿔 암호화한다.
 *
 * <p>풀지 못한 까닭은 데이터 key 번호와 사용자 번호만 경고 로그에 남긴다. 본문과 key 와 AAD 는 남기지 않는다.
 */
@Component
@Slf4j
public class DataKeyService implements TextCipher, BinaryCipher, OwnedTextCipher, UserPurgeKeys {

    private static final Duration UNAVAILABLE_TTL = Duration.ofMinutes(1);

    private final KeyEncryptionKeys keks;
    private final DataKeyWriter writer;
    private final UserDataKeyRepository keys;
    private final KeyCache<Long, DataKey> byId;
    private final KeyCache<KeyOwner, DataKey> byOwner;

    /**
     * 풀지 못한 데이터 key 번호다. 1분 동안 다시 읽지 않고 경고도 다시 남기지 않는다. KEK 를 뺐거나 데이터 key 줄을 지웠을 때
     * 그 사용자의 메시지마다 조회와 경고가 되풀이되지 않게 한다.
     */
    private final KeyCache<Long, Boolean> unavailable;


    public DataKeyService(
        KeyEncryptionKeys keks,
        DataKeyWriter writer,
        UserDataKeyRepository keys,
        DataEncryptionProperties properties,
        Clock clock) {
        this.keks = keks;
        this.writer = writer;
        this.keys = keys;
        this.byId = new KeyCache<>(properties.dekCacheTtl(), properties.dekCacheMaxEntries(), clock);
        this.byOwner = new KeyCache<>(properties.dekCacheTtl(), properties.dekCacheMaxEntries(), clock);
        this.unavailable = new KeyCache<>(UNAVAILABLE_TTL, properties.dekCacheMaxEntries(), clock);
    }


    @Override
    public boolean enabled() {
        return keks.available();
    }


    @Override
    public Optional<SealedText> seal(Long ownerUserId, String aad, String plain) {
        return seal(KeyOwner.user(ownerUserId), aad, plain);
    }


    @Override
    public Optional<String> open(Long keyId, Long ownerUserId, String aad, String sealed) {
        return open(keyId, KeyOwner.user(ownerUserId), aad, sealed);
    }


    @Override
    public Optional<SealedText> seal(KeyOwner owner, String aad, String plain) {
        return sealBytes(owner, aad, plain.getBytes(StandardCharsets.UTF_8));
    }


    @Override
    public Optional<String> open(Long keyId, KeyOwner owner, String aad, String sealed) {
        return openBytes(keyId, owner, aad, sealed).map(plain -> new String(plain, StandardCharsets.UTF_8));
    }


    @Override
    public Optional<byte[]> mac(KeyOwner owner, String purpose, String text) {
        if (!enabled()) {
            return Optional.empty();
        }
        DataKey key = forWriting(owner);
        // 암호화 key 를 HMAC key 로 그대로 쓰지 않는다. 쓰임마다 따로 뽑은 key 를 쓴다
        byte[] derived = hmac(key.secret().getEncoded(), bytes("data_key_mac:" + purpose));
        return Optional.of(hmac(derived, bytes(text)));
    }


    @Override
    public Optional<SealedText> sealBytes(Long ownerUserId, String aad, byte[] plain) {
        return sealBytes(KeyOwner.user(ownerUserId), aad, plain);
    }


    @Override
    public Optional<byte[]> openBytes(Long keyId, Long ownerUserId, String aad, String sealed) {
        return openBytes(keyId, KeyOwner.user(ownerUserId), aad, sealed);
    }


    private Optional<SealedText> sealBytes(KeyOwner owner, String aad, byte[] plain) {
        if (!enabled()) {
            return Optional.empty();
        }
        DataKey key = forWriting(owner);
        String content = AesGcm.seal(key.secret(), plain, bytes(aad));
        return Optional.of(new SealedText(content, key.id()));
    }


    private Optional<byte[]> openBytes(Long keyId, KeyOwner owner, String aad, String sealed) {
        if (unavailable.get(keyId).isPresent()) {
            return Optional.empty();
        }
        DataKey key;
        try {
            key = forReading(keyId);
        } catch (IllegalStateException e) {
            unavailable.put(keyId, Boolean.TRUE);
            log.warn("데이터 key 를 풀지 못했다. 1분 동안 이 key 의 본문은 읽을 수 없는 것으로 본다 keyId={} reason={}", keyId, e.getMessage());
            return Optional.empty();
        }
        try {
            if (!key.owner().equals(owner)) {
                log.warn("데이터 key 의 주인이 본문의 주인과 다르다 keyId={} owner={}", keyId, owner);
                return Optional.empty();
            }
            return Optional.of(AesGcm.open(key.secret(), sealed, bytes(aad)));
        } catch (IllegalStateException e) {
            log.warn("본문을 풀지 못했다 keyId={} owner={} reason={}", keyId, owner, e.getMessage());
            return Optional.empty();
        }
    }


    /**
     * 사용자 정리의 마지막에 그 사용자의 데이터 key 줄을 지운다(ADR-20261101 / user-purge). 부르는 쪽의 트랜잭션 안에서 지운다.
     *
     * <p>지운 뒤에는 그 key 로 감싼 암호문을 백업으로도 풀 수 없다. 커밋한 뒤 메모리에 둔 key 도 모두 버린다. 줄이 없으면 0 이고 다시
     * 불러도 같다. 이 빈은 암호화 경로마다 불리므로 트랜잭션 프록시를 씌우지 않는다. 트랜잭션 밖에서 부르면 커밋 뒤 동작을 걸 수 없어
     * {@link IllegalStateException} 으로 끝난다.
     *
     * @return 지운 줄 수
     */
    @Override
    public int deleteUserKey(Long userId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("deleting a data key requires a transaction");
        }
        int deleted = keys.deleteAllOfUser(userId);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                forgetCachedKeys();
            }
        });
        return deleted;
    }


    /** 메모리에 둔 데이터 key 를 모두 버린다. 검사가 key 를 바꿀 때 쓴다 */
    public void forgetCachedKeys() {
        byId.clear();
        byOwner.clear();
        unavailable.clear();
    }


    private DataKey forWriting(KeyOwner owner) {
        Optional<DataKey> cached = byOwner.get(owner);
        if (cached.isPresent()) {
            return cached.get();
        }
        UserDataKey row = writer.find(owner).orElseGet(() -> create(owner));
        return remember(row);
    }


    private UserDataKey create(KeyOwner owner) {
        try {
            return writer.create(owner);
        } catch (DataIntegrityViolationException e) {
            // 같은 주인의 다른 저장이 먼저 만들었다. 새 트랜잭션에서 다시 읽으면 그 줄이 보인다.
            return writer.find(owner).orElseThrow(() -> e);
        }
    }


    private DataKey forReading(Long keyId) {
        Optional<DataKey> cached = byId.get(keyId);
        if (cached.isPresent()) {
            return cached.get();
        }
        UserDataKey row = keys.findById(keyId).orElseThrow(() -> new IllegalStateException("data key does not exist"));
        return remember(row);
    }


    private DataKey remember(UserDataKey row) {
        KeyOwner owner = row.owner();
        byte[] secret = keks.unwrap(row.kekId(), row.wrappedKey(), owner.wrapBinding());
        DataKey key = new DataKey(row.id(), owner, new SecretKeySpec(secret, "AES"));
        byId.put(row.id(), key);
        byOwner.put(owner, key);
        return key;
    }


    private static byte[] hmac(byte[] key, byte[] message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(message);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is not available", e);
        }
    }


    private static byte[] bytes(String aad) {
        return aad.getBytes(StandardCharsets.UTF_8);
    }
}
