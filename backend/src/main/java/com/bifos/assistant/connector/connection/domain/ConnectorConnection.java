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
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.hibernate.annotations.ColumnDefault;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 사용자 한 사람과 커넥터 하나의 연결이다(ADR-043).
 *
 * <p>상태는 「값이 확인돼 쓸 수 있는가」 다. 에이전트에 설치되고 반영됐는지는 바인딩({@link ConnectorBinding})이 갖는다.
 * 연결의 메서드는 에이전트를 켜거나 끄지 않는다(ADR-083).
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

    /** 연결의 칸 값을 대시보드 plugin 의 보관 파일에 둔 적이 있다. 옛 연결은 연결 확인이 값을 옮길 때 참이 된다(ADR-083). */
    @Column(name = "vault_stored", nullable = false)
    private boolean vaultStored;

    /** 마지막 확인에서 MCP 서버가 낸 도구 가운데 manifest 가 선언하지 않은 수다. 그 도구의 호출은 거절된다. */
    @Column(name = "undeclared_tools", nullable = false)
    private int undeclaredTools;

    /**
     * 표준 플러그인 연결의 마지막 확인에서 MCP 서버가 낸 도구와 읽기 표시다. 표준 플러그인이 아니거나 확인하기 전이면 null 이다.
     * {@code ListedToolsConverter} 가 JSON 텍스트로 읽고 쓴다(ADR-20261101 / plugin-without-assistant-json).
     */
    @Column(name = "listed_tools", columnDefinition = "TEXT")
    private ListedTools listedTools;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * 칸 값이나 비밀 앞부분이 바뀌어 저장된 마지막 시각이다. 연결이 만든 예약 작업은 이 뒤에 성공한 발화만 직전 실행으로 넘긴다
     * (docs/features/proactive/spending-review/design.md 의 「발화」). 이 칸을 더하기 전에 저장한 연결은 비어 있다.
     */
    @Column(name = "settings_changed_at")
    private Instant settingsChangedAt;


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


    /** 에이전트 없는 연결이다. 값은 보관 파일에 두고 에이전트에는 바인딩으로 붙인다(ADR-083). */
    public static ConnectorConnection pending(Long userId, String connectorId, Instant now) {
        return new ConnectorConnection(userId, connectorId, now);
    }


    /**
     * 보관 파일의 이름이다. 연결 번호 앞에 {@code c} 를 붙인다. 저장한 뒤에만 부른다.
     *
     * <p>형식은 {@code docs/features/connectors/connector/README.md} 의 「보관 파일」 이 갖는다.
     */
    public String vault() {
        return vaultOf(id);
    }


    /** 연결 번호로 보관 파일의 이름을 만든다. 엔티티를 읽지 않는 정리 경로가 쓴다. */
    public static String vaultOf(Long connectionId) {
        return "c" + connectionId;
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
        now = nextRevision(now);
        if (!fields.values().equals(this.fields.values()) || !fields.secretPrefixes().equals(this.fields.secretPrefixes())) {
            this.settingsChangedAt = now;
        }
        this.fields = fields;
        this.vaultStored = true;
        this.undeclaredTools = 0;
        this.listedTools = null;
        this.status = ConnectionStatus.READY;
        this.checkedAt = now;
        this.updatedAt = now;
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
     * 서비스가 단추 연결의 갱신을 거절했다. 다시 연결할 때까지 준비 안 됨으로 두고 표시를 남긴다. 단추 연결에서만 부른다.
     */
    public void reconnectRequired(Instant now) {
        now = nextRevision(now);
        this.fields = new ConnectionFields(
            fields.values(), fields.secretPrefixes(), new ConnectionAuth(fields.auth().provider(), true));
        this.status = ConnectionStatus.PENDING;
        this.updatedAt = now;
    }


    /**
     * 다시 연결 필요였던 단추 연결이 새 토큰을 받았다. 표시만 지운다. 쓸 수 있는지는 이어지는 확인 도구가 정하므로 상태와 revision 은
     * 그대로 둔다.
     */
    public void reconnectResolved() {
        this.fields = new ConnectionFields(
            fields.values(), fields.secretPrefixes(), new ConnectionAuth(fields.auth().provider(), false));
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
     * 바인딩을 모두 떼고 보관 파일을 지웠다. 행은 이력을 위해 남기고 칸 값과 비밀 앞부분을 비운다.
     *
     * <p>재시작 대기는 바인딩이 갖고, 뗀 바인딩은 행이 지워지므로 여기 남길 대기가 없다.
     */
    public void disconnected(Instant now) {
        now = nextRevision(now);
        this.status = ConnectionStatus.DISCONNECTED;
        this.fields = ConnectionFields.empty();
        this.vaultStored = false;
        this.undeclaredTools = 0;
        this.listedTools = null;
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
