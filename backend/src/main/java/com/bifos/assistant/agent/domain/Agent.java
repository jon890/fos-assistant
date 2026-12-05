package com.bifos.assistant.agent.domain;

import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.shared.domain.AuditedEntity;
import com.bifos.assistant.agent.domain.type.AgentColor;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.ColumnDefault;
import org.springframework.data.domain.AfterDomainEventPublication;
import org.springframework.data.domain.DomainEvents;

@Entity
@Table(name = "agent")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Accessors(fluent = true)
public class Agent extends AuditedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Getter
    private Long id;

    @Column(nullable = false, unique = true, length = 64)
    @Getter
    private String code;

    @Column(nullable = false, length = 100)
    @Getter
    private String name;

    @Column(name = "hermes_profile", nullable = false, unique = true, length = 64)
    @Getter
    private String hermesProfile;

    @Column(name = "api_base_url", nullable = false, length = 255)
    @Getter
    private String apiBaseUrl;

    /**
     * 이 에이전트의 새 실행이 도는 런타임이다. 관리자만 바꾸고 기본은 Hermes 다(ADR-20261121 / acp-runtime).
     *
     * <p>Hermes 가 아니어도 {@code hermesProfile} 과 {@code apiBaseUrl} 은 그대로 둔다. 되돌리면 그 값으로 다시 돈다.
     */
    @Enumerated(EnumType.STRING)
    @ColumnDefault("'HERMES'")
    @Column(nullable = false, length = 20)
    @Getter
    private RuntimeKind runtime = RuntimeKind.HERMES;

    @Enumerated(EnumType.STRING)
    @Column(name = "cost_mode", nullable = false, length = 20)
    @Getter
    private CostMode costMode;

    @Enumerated(EnumType.STRING)
    @Column(name = "credential_scope", nullable = false, length = 20)
    @Getter
    private CredentialScope credentialScope;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Getter
    private AgentVisibility visibility;

    @Column(name = "owner_user_id")
    @Getter
    private Long ownerUserId;

    @Column(nullable = false)
    @Getter
    private boolean enabled;

    /**
     * 참이면 Control Plane 이 이 에이전트의 profile 을 만들었다.
     *
     * <p>지울 때 Hermes profile 까지 거두는 것은 이 값이 참일 때뿐이다. 관리자가 운영에서 만든 profile 과
     * 사용자의 기본 profile 을 가리키는 에이전트는 거짓이다(ADR-033).
     */
    @Column(name = "profile_managed", nullable = false)
    @Getter
    private boolean profileManaged;

    /**
     * 「먼저 살펴보기에 쓰기 도구 허용」 이다. 관리자만 바꾼다(ADR-082).
     *
     * <p>참이면 이 에이전트의 먼저 살펴보기가 쓰기 toolset 과 결과물 쓰기를 쓰고 커넥터 쓰기를 승인 카드로 보낸다. 살펴보기는 시작할 때
     * 이 값을 자기 줄에 옮겨 적고 그 값으로 경계를 정한다. 그래서 도중에 바꿔도 이미 시작한 살펴보기는 바뀌지 않는다.
     */
    @Column(name = "proactive_check_writes_allowed", nullable = false)
    @Getter
    private boolean proactiveCheckWritesAllowed;

    /**
     * 지운 시각. 비어 있으면 지우지 않았다.
     *
     * <p>지운 지 {@code assistant.agents.purge-after} 가 지나면 정리 작업이 행을 지운다(ADR-20261009 / agent-purge). 대화, 실행,
     * 사용량은 행이 없어도 「지운 에이전트」 로 그린다.
     */
    @Column(name = "deleted_at")
    @Getter
    private Instant deletedAt;

    /** 한 줄 소개. 비어 있으면 화면이 할 수 있는 일로 대신 보인다({@link AgentIntroduction}). */
    @Column(length = AgentIntroduction.MAX_DESCRIPTION_CHARS)
    @Getter
    private String description;

    /** {@link AgentIntroduction#ICONS} 가운데 하나. 비어 있으면 화면이 이름 첫 글자를 그린다. */
    @Column(length = 16)
    @Getter
    private String icon;

    /** 이름표의 색. 비어 있으면 화면이 {@code code} 로 정한 자동 색을 쓴다. */
    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    @Getter
    private AgentColor color;

    /**
     * Control Plane 이 스스로 켜려고 기다리는 기본 도구 이름을 쉼표로 이은 글이다(ADR-20261119 / image-gen-defaults).
     *
     * <p>엔티티 저장이 이 칸을 쓰지 않는다. 먼저 읽어 둔 에이전트를 나중에 저장해도 그 사이 비운 값을 되살리지 않게 하려는 것이다.
     * 쓰기는 {@code AgentRepository} 의 전용 쿼리만 한다.
     */
    @Column(name = "pending_default_toolsets", insertable = false, updatable = false, length = 255)
    @Getter(AccessLevel.NONE)
    private String pendingDefaultToolsets;

    /**
     * 기동 작업이 local 로 켜졌을 수 있는 셸을 한 번 점검해야 하는가(ADR-20261120 / no-local-shell).
     *
     * <p>배포 전에 있던 에이전트만 마이그레이션이 참으로 둔다. 점검을 끝내면 거짓이 되고, 그 뒤로는 정책 밖이어도 셸을 끄지 않는다.
     * 쓰기는 {@code AgentRepository} 의 전용 쿼리만 한다.
     */
    @Column(name = "sandbox_check_pending", insertable = false, updatable = false)
    @Getter(AccessLevel.NONE)
    private Boolean sandboxCheckPending;

    /**
     * 아직 한 번도 저장하지 않은 새 에이전트다. 데이터베이스에서 읽은 에이전트는 거짓이다.
     */
    @Transient
    private boolean created;


    private Agent(
        String code,
        String name,
        String hermesProfile,
        String apiBaseUrl,
        CostMode costMode,
        CredentialScope credentialScope,
        AgentVisibility visibility,
        Long ownerUserId) {
        this.code = code;
        this.name = name;
        this.hermesProfile = hermesProfile;
        this.apiBaseUrl = stripTrailingSlash(apiBaseUrl);
        this.costMode = costMode;
        this.credentialScope = credentialScope;
        this.visibility = visibility;
        this.ownerUserId = ownerUserId;
        this.enabled = true;
        this.created = true;
    }


    /**
     * 처음 저장할 때 {@link AgentCreated} 를 한 번 낸다. 저장소의 저장이 끝난 직후 Spring Data 가 읽는다.
     *
     * <p>사건을 받는 쪽이 번호를 쓰므로 저장이 끝나 번호가 정해진 뒤에 나가야 한다.
     */
    @DomainEvents
    List<AgentCreated> createdEvents() {
        return created ? List.of(new AgentCreated(this)) : List.of();
    }


    @AfterDomainEventPublication
    void clearCreatedEvents() {
        created = false;
    }


    public static Agent of(
        String code,
        String name,
        String hermesProfile,
        String apiBaseUrl,
        CostMode costMode,
        CredentialScope credentialScope,
        AgentVisibility visibility,
        Long ownerUserId) {
        return new Agent(
            code, name, hermesProfile, apiBaseUrl, costMode, credentialScope, visibility, ownerUserId);
    }


    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }


    /**
     * Control Plane 이 이 에이전트의 profile 을 만들었다고 적는다. 지울 때 그 profile 까지 거둔다.
     */
    public void markManagedProfile() {
        this.profileManaged = true;
    }


    /**
     * 지운 에이전트로 적고 끈다.
     *
     * <p>꺼 두는 것은 {@code enabled} 만 보는 곳에서도 새 대화가 시작되지 않게 하기 위해서다.
     */
    public void markDeleted(Instant now) {
        this.deletedAt = now;
        this.enabled = false;
    }


    public boolean isDeleted() {
        return deletedAt != null;
    }


    /**
     * 이 에이전트의 대화에 사진을 붙일 수 있다.
     *
     * <p>주인이 있는 비공개 에이전트만 받는다. 공유 에이전트는 실행 요청자와 고정 첨부 mount 의 주인이 다를 수 있다.
     * 받을지 판정하는 곳은 모두 이 메서드를
     * 부른다.
     */
    public boolean acceptsAttachments() {
        return visibility == AgentVisibility.PRIVATE
            && ownerUserId != null;
    }


    /** 이 사용자가 올린 첨부를 이 에이전트에게 줄 수 있다. 그 사용자가 주인인 비공개 에이전트만이다(ADR-091). */
    public boolean acceptsAttachmentsFrom(Long userId) {
        return acceptsAttachments() && ownerUserId.equals(userId);
    }


    /**
     * Hermes 가 셸·파일·사진 도구를 돌릴 격리 실행 공간의 주인 키다(ADR-091, ADR-20261203 / open-tool-tiers).
     *
     * <p>주인이 있는 비공개 에이전트는 {@code u<사용자 번호>} 로 그 사용자의 에이전트들이 한 공간을 나눠 쓴다. 그룹 공개 에이전트와
     * 주인이 없는 에이전트는 {@code a<에이전트 번호>} 로 그 에이전트만의 공간을 쓴다. 여러 사용자가 함께 쓰므로 주인의 파일이 보이면
     * 안 되기 때문이다. 도구 저장과 스킬 게시가 같은 값을 보내야 하므로 규칙을 여기 한 곳에 둔다.
     */
    public String sandboxOwner() {
        return sandboxOwner(id, ownerUserId, visibility);
    }


    /** 엔티티를 읽지 않는 사용자 정리도 같은 실행 공간 주인 키를 쓴다. */
    public static String sandboxOwner(Long agentId, Long ownerUserId, AgentVisibility visibility) {
        return ownerUserId != null && visibility == AgentVisibility.PRIVATE ? "u" + ownerUserId : "a" + agentId;
    }


    /** 기동 작업이 local 셸을 한 번 점검해야 하는 에이전트인가(ADR-20261120 / no-local-shell). */
    public boolean sandboxCheckPending() {
        // 저장 직후 다시 읽기 전에는 값이 없다. 새 에이전트는 점검 대상이 아니다.
        return Boolean.TRUE.equals(sandboxCheckPending);
    }


    /** Control Plane 이 스스로 켜려고 기다리는 기본 도구 이름이다. 없으면 빈 목록이다. */
    public List<String> pendingToolsets() {
        if (pendingDefaultToolsets == null || pendingDefaultToolsets.isBlank()) {
            return List.of();
        }
        return List.of(pendingDefaultToolsets.split(","));
    }


    public boolean isReadableBy(Long userId) {
        return visibility == AgentVisibility.GROUP || Objects.equals(ownerUserId, userId);
    }


    /**
     * 「먼저 살펴보기에 쓰기 도구 허용」 을 켜거나 끈다. 관리자 경로만 부른다.
     */
    public void changeProactiveCheckWritesAllowed(boolean allowed) {
        this.proactiveCheckWritesAllowed = allowed;
    }


    /** 이름과 소개, 아이콘, 색을 한 번에 바꾼다. 값 판정은 {@link AgentIntroduction#of} 가 끝냈다. */
    public void changeIntroduction(AgentIntroduction introduction) {
        this.name = introduction.name();
        this.description = introduction.description();
        this.icon = introduction.icon();
        this.color = introduction.color();
    }


    public void changeAccess(boolean enabled, AgentVisibility visibility, Long ownerUserId) {
        this.enabled = enabled;
        this.visibility = visibility;
        this.ownerUserId = ownerUserId;
    }


    /**
     * 이 에이전트의 새 실행이 도는 곳이다.
     *
     * <p>Hermes 의 격리 단위는 profile 이다. 그 밖의 런타임은 주인마다 프로세스와 디렉터리를 따로 두므로 주인 번호가 단위다. 주인이
     * 없는 에이전트는 런타임을 바꾸지 못하지만, 그런 줄이 있어도 다른 사용자와 섞이지 않게 에이전트 번호로 나눈다.
     */
    public RuntimeTarget runtimeTarget() {
        if (runtime == RuntimeKind.HERMES) {
            return new RuntimeTarget(RuntimeKind.HERMES, apiBaseUrl, hermesProfile);
        }
        return new RuntimeTarget(runtime, null, ownerUserId == null ? "agent-" + id : "user-" + ownerUserId);
    }


    /**
     * 이미 보낸 실행이 돈 곳이다. 실행 기록에 저장된 런타임과 격리 단위로 만든다.
     *
     * <p>에이전트의 런타임이나 격리 단위가 바뀐 뒤에도 그 실행의 조회, 중지, 삭제는 실행이 돈 곳으로 가야 한다.
     */
    public RuntimeTarget runtimeTargetOf(RuntimeKind storedKind, String storedUnit) {
        return new RuntimeTarget(storedKind, storedKind == RuntimeKind.HERMES ? apiBaseUrl : null, storedUnit);
    }


    /** 관리 화면에 보일 런타임의 이름이다. */
    public String runtimeName() {
        return runtime.name();
    }


    /** 런타임을 바꾼다. 관리자 경로만 부르고, 바꿔도 되는 에이전트인지는 부르는 쪽이 먼저 본다. */
    public void changeRuntime(RuntimeKind runtime) {
        this.runtime = runtime;
    }


    /**
     * Hermes API 주소를 바꾼다.
     *
     * <p>생성자와 같게 끝의 {@code /} 를 떼고 저장한다. 그러지 않으면 {@code //v1/runs} 처럼 부르게 된다.
     */
    public void changeApiBaseUrl(String apiBaseUrl) {
        this.apiBaseUrl = stripTrailingSlash(apiBaseUrl.strip());
    }
}
