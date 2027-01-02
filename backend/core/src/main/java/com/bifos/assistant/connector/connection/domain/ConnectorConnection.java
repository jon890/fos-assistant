package com.bifos.assistant.connector.connection.domain;

import com.bifos.assistant.shared.domain.CreatedAtEntity;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.hibernate.annotations.ColumnDefault;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.springframework.data.domain.AfterDomainEventPublication;
import org.springframework.data.domain.DomainEvents;

/**
 * 사용자 한 사람과 커넥터 하나의 연결이다(ADR-20261204 / connector-generic-connection).
 *
 * <p>상태는 「값이 확인돼 쓸 수 있는가」 다. 에이전트에 설치되고 반영됐는지는 바인딩({@link ConnectorBinding})이 갖는다.
 * 연결의 메서드는 에이전트를 켜거나 끄지 않는다(ADR-20261204 / connector-binding).
 *
 * <p>상태를 바꾸는 메서드는 시각을 인자로 받는다. 비밀 칸의 원문을 받는 메서드는 두지 않는다.
 */
@Entity
@Table(
    name = "connector_connection",
    uniqueConstraints = @UniqueConstraint(
        name = "uk_connector_connection_user_connector",
        columnNames = {"user_id", "connector_id"}))
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ConnectorConnection extends CreatedAtEntity {
    /** {@code fields} 열의 크기다. 저장할 JSON 텍스트가 이보다 길면 등록을 받지 않는다. */
    public static final int FIELDS_LENGTH = 4000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "connector_id", nullable = false, length = 64)
    private String connectorId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ConnectionStatus status;

    /** JSON 텍스트 열이다. {@code ConnectionFieldsConverter} 가 자동으로 읽고 쓴다. */
    @Column(nullable = false, length = FIELDS_LENGTH)
    private ConnectionFields fields;

    @ColumnDefault("true")
    @Column(name = "briefing_enabled", nullable = false, insertable = false, updatable = false)
    private boolean briefingEnabled = true;

    @Column(name = "checked_at")
    private Instant checkedAt;

    /**
     * 비서가 이 연결의 도구를 마지막으로 성공해 쓴 시각이다. 쓴 적이 없으면 null 이다. 읽기만 한다. 쓰기는 {@code ConnectionUses} 의 조건부
     * update 가 한다. 오래된 엔티티 저장이 새 시각을 덮지 않고, 사용이 연결의 개정({@link #updatedAt})을 바꾸지 않게 하려는 것이다.
     */
    @Column(name = "last_used_at", insertable = false, updatable = false)
    private Instant lastUsedAt;

    /**
     * 지금 계정의 값을 저장한 개정({@link #updatedAt})이다. 이보다 앞서 읽은 연결이나 앞서 시작한 호출의 성공은 앞 계정의 것일 수 있어
     * {@link #lastUsedAt} 에 적지 않는다. 읽기만 한다. 쓰기는 {@code ConnectorConnectionRepository.startAccount} 가 한다. 이 칸을 더하기 전의
     * 연결은 비어 있고 비면 경계가 없다.
     */
    @Column(name = "account_since", insertable = false, updatable = false)
    private Instant accountSince;

    /**
     * 값을 Hermes 쪽 보관 파일에 쓴 적이 있는 연결이다. 지금은 값을 암호문 칸에만 써서 새로 참이 되지 않고, 해제하면 거짓이 된다
     * (docs/features/platform/user-secret-store/design.md 의 「값 보관」).
     */
    @Column(name = "vault_stored", nullable = false)
    private boolean vaultStored;

    /**
     * 연결 값 JSON 을 주인의 데이터 key 로 감싼 암호문이다. 읽기만 한다. 쓰기는 {@code ConnectorConnectionRepository} 의 전용
     * update 가 한다. 다른 경로가 오래된 엔티티를 저장해 새 암호문을 덮지 않게 하려는 것이다.
     */
    @Column(name = "secrets_sealed", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String secretsSealed;

    /** {@link #secretsSealed} 를 감싼 데이터 key 번호다. 읽기만 한다. */
    @Column(name = "secrets_key_id", insertable = false, updatable = false)
    private Long secretsKeyId;

    @Column(name = "last_purchase_card", columnDefinition = "MEDIUMTEXT", insertable = false, updatable = false)
    private String lastPurchaseCard;

    @Column(name = "last_purchase_card_key_id", insertable = false, updatable = false)
    private Long lastPurchaseCardKeyId;

    @Column(name = "last_purchase_approved_at", insertable = false, updatable = false)
    private Instant lastPurchaseApprovedAt;

    /** 마지막 확인에서 MCP 서버가 낸 도구 가운데 manifest 가 선언하지 않은 수다. 그 도구의 호출은 거절된다. */
    @Column(name = "undeclared_tools", nullable = false)
    private int undeclaredTools;

    /**
     * 표준 플러그인 연결의 마지막 확인에서 MCP 서버가 낸 도구와 읽기 표시다. 표준 플러그인이 아니거나 확인하기 전이면 null 이다.
     * {@code ListedToolsConverter} 가 JSON 텍스트로 읽고 쓴다(ADR-20261101 / plugin-without-assistant-json).
     */
    @Column(name = "listed_tools", columnDefinition = "TEXT")
    private ListedTools listedTools;

    /**
     * 중계하는 원격 플러그인 연결의 마지막 확인에서 원격 서버가 낸 {@code initialize} 와 {@code tools/list} 결과 JSON 이다. 값 없는 목록 요청이
     * 거절되면 Control Plane 중계가 이것으로 답한다(docs/features/platform/user-secret-store/design.md 의 「PR3 원격 중계」). 비밀이 아니다.
     * 비어 있으면 연결 확인이나 다시 등록이 목록을 적을 때까지 중계로 설치하지 않는다.
     *
     * <p>읽기만 한다. 쓰기는 {@code RelayToolStore} 의 전용 update 가 한다. 오래된 엔티티 저장이 중계가 쓴 새 목록을 덮지 않게 하려는 것이다.
     */
    @Column(name = "relay_tools", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String relayTools;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * 칸 값이나 비밀 앞부분이 바뀌어 저장된 마지막 시각이다. 연결이 만든 예약 작업은 이 뒤에 성공한 발화만 직전 실행으로 넘긴다
     * (docs/features/proactive/spending-review/design.md 의 「발화」). 이 칸을 더하기 전에 저장한 연결은 비어 있다.
     */
    @Column(name = "settings_changed_at")
    private Instant settingsChangedAt;

    /** 이번 저장에서 값을 저장한 시각이다. 저장하지 않는 칸이고 사건을 낸 뒤 지운다. */
    @Transient
    @Getter(AccessLevel.NONE)
    private Instant storedAt;


    private ConnectorConnection(Long userId, String connectorId, Instant now) {
        this.userId = userId;
        this.connectorId = connectorId;
        this.status = ConnectionStatus.PENDING;
        this.fields = ConnectionFields.empty();
        this.updatedAt = now;
    }


    /**
     * 단추 연결을 시작할 때 보관 파일 이름을 정하려고 미리 만드는 행이다. 연결이 끝나기 전에는 화면에 연결로 보이지 않게 해제 상태로 둔다.
     */
    public static ConnectorConnection reserved(Long userId, String connectorId, Instant now) {
        ConnectorConnection connection = new ConnectorConnection(userId, connectorId, now);
        connection.status = ConnectionStatus.DISCONNECTED;
        return connection;
    }


    /** 에이전트 없는 연결이다. 값은 연결 줄의 암호문 칸에 두고(ADR-20261202 / connector-secrets) 에이전트에는 바인딩으로 붙인다(ADR-20261204 / connector-binding). */
    public static ConnectorConnection pending(Long userId, String connectorId, Instant now) {
        return new ConnectorConnection(userId, connectorId, now);
    }


    /**
     * 보관 파일의 이름이다. 연결 번호 앞에 {@code c} 를 붙인다. 저장한 뒤에만 부른다.
     *
     * <p>형식은 {@code docs/features/connectors/connector/flow.md} 의 「연결 값을 두는 곳」 이 가리키는 대시보드 plugin 계약이 갖는다. 값 받기의
     * 연결 이름({@code connection})도 같은 글이다.
     */
    public String vault() {
        return vaultOf(id);
    }


    /** 연결 번호로 보관 파일의 이름을 만든다. 엔티티를 읽지 않는 정리 경로가 쓴다. */
    public static String vaultOf(Long connectionId) {
        return "c" + connectionId;
    }


    /** 바인딩에 붙일 값이 있는가. 암호문이 있거나, 보관 파일에만 값을 쓴 옛 연결이다. */
    public boolean valuesStored() {
        return secretsSealed != null || legacyVault();
    }


    /**
     * 보관 파일에 값을 쓴 연결로 볼 수 있는가. 그 표시가 있고, "다시 연결 필요" 로 남은 직접 입력 연결이 아니다. 옮기지 못한
     * 연결의 남은 파일로는 값을 내주지 않는다(스펙 DECISION18). 단추 연결의 다시 연결 필요는 갱신 거절의 표시라 여기서 보지 않는다.
     */
    public boolean legacyVault() {
        return vaultStored && (fields.auth().usesOAuth() || !fields.auth().reconnectRequired());
    }


    /**
     * 값을 요청 본문으로 보내는 연결인가. 암호문이 있다. 거짓이면 값 없이 보내고 대시보드가 부르지 않고 거절한다
     * (docs/features/platform/user-secret-store/design.md 의 「Control Plane 이 부르는 경로」). 암호문은 카탈로그가 방식을 알려 주는
     * 대시보드와 등록할 때만 쓴다. Hermes 쪽에 남은 파일이 있는지({@link #vaultStored})와는 따로 본다.
     */
    public boolean valuesInBody() {
        return secretsSealed != null;
    }


    /**
     * 전용 update 로 암호문 칸을 바꾼 뒤 같은 트랜잭션의 이 엔티티도 그 상태를 보게 한다. 두 칸은 쓰지 않는 칸이라 저장해도 DB 에 쓰지 않는다.
     * 맞추지 않으면 첫 암호문을 쓴 등록이 이어서 준비하는 재설치가 암호문 없음으로 보고 옛 보관 파일로 설치한다.
     */
    public void secretsWritten(String sealed, Long keyId) {
        this.secretsSealed = sealed;
        this.secretsKeyId = keyId;
    }


    /** 전용 update 로 새 계정의 시작을 적은 뒤 같은 트랜잭션의 이 엔티티도 그 상태를 보게 한다. */
    public void accountStarted(Instant since) {
        this.accountSince = since;
        this.lastUsedAt = null;
    }


    /** {@code RelayToolStore} 로 마지막 목록을 쓴 뒤 같은 트랜잭션의 이 엔티티도 그 상태를 보게 한다. */
    public void recordRelayTools(String relayTools) {
        this.relayTools = relayTools;
    }


    /**
     * 확인 도구가 통과한 값을 보관 파일에 썼다. 비밀이 아닌 칸 값과 비밀 앞부분을 적고 쓸 수 있는 연결로 둔다.
     *
     * <p>세어 둔 선언 밖 도구 수와 받은 도구 목록은 값이 바뀌었으므로 비운다. 다음 연결 확인이 다시 센다. 표준 플러그인은 부르는 쪽이
     * 이 값으로 받은 도구 목록을 바로 {@link #recordListedTools} 로 적는다.
     *
     * <p>칸 값이나 비밀 앞부분이 앞의 값과 다를 때만 설정을 바꾼 시각을 적는다. 같은 값으로 다시 등록하거나 단추 연결을 다시 해 토큰만 바뀐
     * 것은 설정이 바뀐 것이 아니다. 해제하면 값을 비우므로 해제 뒤 다시 연결은 늘 바뀐 것이다.
     */
    public void connected(ConnectionFields fields, Instant now) {
        connected(fields, now, true);
    }


    /**
     * {@link #connected(ConnectionFields, Instant)} 와 같다. 값을 암호문 칸에만 썼으면 {@code vaultWritten} 이 거짓이다. 그때도 앞서 적은
     * {@code vaultStored} 는 그대로 둔다. 거짓으로 바꾸는 것은 해제뿐이다.
     */
    public void connected(ConnectionFields fields, Instant now, boolean vaultWritten) {
        now = nextRevision(now);
        if (!fields.values().equals(this.fields.values()) || !fields.secretPrefixes().equals(this.fields.secretPrefixes())) {
            this.settingsChangedAt = now;
        }
        this.fields = fields.withAgentsOf(this.fields);
        this.vaultStored = vaultWritten || this.vaultStored;
        this.undeclaredTools = 0;
        this.listedTools = null;
        this.status = ConnectionStatus.READY;
        this.checkedAt = now;
        this.updatedAt = now;
        this.storedAt = now;
    }


    /** 값을 저장했다는 사건이다. 저장소의 {@code save} 가 커밋 전에 한 번 낸다. */
    @DomainEvents
    List<ConnectionValuesStored> storedEvents() {
        return storedAt == null ? List.of() : List.of(new ConnectionValuesStored(userId, connectorId, storedAt));
    }


    @AfterDomainEventPublication
    void clearStoredEvents() {
        storedAt = null;
    }


    /** 연결했지만 서비스가 권한 갱신을 거절해 사용자가 다시 연결해야 하는가. 연결을 마친 적 없는 줄과 사용자가 끊은 줄은 아니다. */
    public boolean reconnectRequired() {
        return status == ConnectionStatus.PENDING && fields.auth().reconnectRequired();
    }


    /** 확인 도구가 통과했다. */
    public void ready(Instant now) {
        now = nextRevision(now);
        this.status = ConnectionStatus.READY;
        this.checkedAt = now;
        this.updatedAt = now;
    }


    public void pending(Instant now) {
        now = nextRevision(now);
        this.status = ConnectionStatus.PENDING;
        this.updatedAt = now;
    }


    /**
     * 다시 연결할 때까지 준비 안 됨으로 두고 표시를 남긴다. 서비스가 단추 연결의 갱신을 거절했을 때다.
     */
    public void reconnectRequired(Instant now) {
        now = nextRevision(now);
        this.fields = fields.withAuth(new ConnectionAuth(fields.auth().provider(), true));
        this.status = ConnectionStatus.PENDING;
        this.updatedAt = now;
    }


    /**
     * 다시 연결 필요였던 단추 연결이 새 토큰을 받았다. 표시만 지운다. 쓸 수 있는지는 이어지는 확인 도구가 정하므로 상태와 revision 은
     * 그대로 둔다.
     */
    public void reconnectResolved() {
        this.fields = fields.withAuth(new ConnectionAuth(fields.auth().provider(), false));
    }


    /**
     * 떨어진 에이전트를 원래 에이전트로 적는다. 독립 기능 플러그인을 다시 연결하면 새 에이전트를 만들지 않고 원래 에이전트에 붙이려고
     * 쓴다(docs/features/connectors/connector/flow.md 의 「연결 뒤 붙이기」). 앞의 기록을 바꿀지는 부르는 쪽({@code HomeAgents})이 정한다.
     * 값이 바뀐 것이 아니라 revision 은 그대로 둔다.
     */
    public void leftHome(Long agentId) {
        this.fields = fields.withHomeAgent(agentId);
    }


    /** 사용자가 마지막으로 붙어 있던 에이전트에서 직접 뗐다. 연결을 끊거나 사용자가 다시 붙일 때까지 저절로 붙이지 않는다. */
    public void detachedByOwner(Long agentId) {
        this.fields = fields.withDetachedAgent(agentId);
    }


    /** 에이전트에 붙이는 설치가 거절되지 않고 끝났다. 직접 뗀 기록을 지운다. */
    public void attached() {
        this.fields = fields.withDetachedAgent(null);
    }


    /** 이 연결을 맡기려고 서버가 만든 에이전트를 원래 에이전트로 적는다. */
    public void recordHomeAgent(Long agentId) {
        this.fields = fields.withHomeAgent(agentId);
    }


    /** 붙어 있던 에이전트를 지운다. 원래 에이전트였으면 기록을 비워, 다음에 끊을 때 붙어 있는 에이전트가 그 자리를 잇게 한다. */
    public void agentDeleted(Long agentId) {
        if (agentId.equals(fields.homeAgent())) {
            this.fields = fields.withHomeAgent(null);
        }
    }


    /** 다시 연결할 때 붙일 원래 에이전트의 번호다. 그사이 지웠을 수 있다. */
    public Optional<Long> homeAgent() {
        return Optional.ofNullable(fields.homeAgent());
    }


    /**
     * 사용자가 직접 떼어 붙은 곳이 없어졌을 때 마지막으로 뗀 에이전트의 번호다. 그사이 지웠을 수 있다. 다시 붙이는 설치가 끝날 때까지 남으므로,
     * 지금 떨어져 있는지는 붙은 줄이 없는지와 함께 본다.
     */
    public Optional<Long> detachedAgent() {
        return Optional.ofNullable(fields.detachedAgent());
    }


    public void recordUndeclaredTools(int count) {
        this.undeclaredTools = count;
    }


    /** 표준 플러그인의 연결 확인이 받은 도구 목록으로 바꾼다. 빠진 도구의 상시 허락은 부르는 쪽이 같은 트랜잭션에서 거둔다. */
    public void recordListedTools(ListedTools tools) {
        this.listedTools = tools;
    }


    /** 그 도구가 마지막 확인에서 읽기 표시를 받았는가. 표준 플러그인이 아니거나 확인하기 전이면 거짓이다. */
    public boolean readOnlyMarked(String toolName) {
        return listedTools != null && listedTools.readOnly(toolName);
    }


    /**
     * 승인 실행이 받은 표시가 거짓인 도구의 읽기 표시를 거둔다. 받은 도구 목록이 없는 연결이면 아무것도 하지 않는다.
     *
     * @return 받은 도구 목록이 있는 연결인가. 참이면 부르는 쪽이 그 도구의 상시 허락을 같은 트랜잭션에서 거둔다
     */
    public boolean unmarkReadOnly(String toolName) {
        if (listedTools == null) {
            return false;
        }
        this.listedTools = listedTools.withoutReadOnly(toolName);
        return true;
    }


    /**
     * 바인딩을 모두 떼고 보관 파일을 지웠다. 행은 이력을 위해 남기고 칸 값과 비밀 앞부분, 사용자가 직접 뗀 기록을 비운다. 다시
     * 연결하는 것은 쓰겠다는 뜻이라 원래 에이전트의 번호만 남긴다.
     *
     * <p>재시작 대기는 바인딩이 갖고, 뗀 바인딩은 행이 지워지므로 여기 남길 대기가 없다.
     */
    public void disconnected(Instant now) {
        now = nextRevision(now);
        this.status = ConnectionStatus.DISCONNECTED;
        this.fields = ConnectionFields.empty().withAgentsOf(this.fields).withDetachedAgent(null);
        this.vaultStored = false;
        this.undeclaredTools = 0;
        this.listedTools = null;
        // DB 의 두 값은 암호문을 비우는 clearSecrets 가 함께 비운다.
        this.relayTools = null;
        this.lastUsedAt = null;
        this.checkedAt = now;
        this.updatedAt = now;
    }


    /** DB의 마이크로초 정밀도에서 고정 시계와 되돌아간 시계도 이전 revision을 재사용하지 않는다. */
    private Instant nextRevision(Instant now) {
        Instant candidate = now.truncatedTo(ChronoUnit.MICROS);
        Instant previous = updatedAt.truncatedTo(ChronoUnit.MICROS);
        return candidate.isAfter(previous) ? candidate : previous.plus(1, ChronoUnit.MICROS);
    }
}
