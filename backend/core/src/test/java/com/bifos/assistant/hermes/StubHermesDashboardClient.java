package com.bifos.assistant.hermes;

import com.bifos.assistant.hermes.application.port.HermesDashboardClient;
import com.bifos.assistant.hermes.application.port.HermesRequestRejected;
import com.bifos.assistant.hermes.application.dto.SoulDocument;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 대시보드를 부르지 않고 무엇이 불렸는지만 기록하는 대역이다.
 *
 * <p>{@code .env} 에 실제로 들어간 것을 단언할 수 있어야 하므로 profile 마다 쓴 값을 그대로 담는다.
 * 어느 호출에서 실패할지는 {@code failOn*} 으로 정한다.
 */
public class StubHermesDashboardClient implements HermesDashboardClient {

    private final List<String> createdProfiles = new ArrayList<>();
    private final List<String> deletedProfiles = new ArrayList<>();
    private final Map<String, Map<String, String>> env = new LinkedHashMap<>();
    private final Map<String, String> souls = new LinkedHashMap<>();
    private final List<SoulWrite> soulWrites = new ArrayList<>();
    private final List<EnvWrite> envWrites = new ArrayList<>();

    private Supplier<RuntimeException> createFailure;
    private Supplier<RuntimeException> lateCreateFailure;
    private Supplier<RuntimeException> putEnvFailure;
    private Supplier<RuntimeException> deleteFailure;
    private Supplier<RuntimeException> readSoulFailure;
    private Supplier<RuntimeException> putSoulFailure;


    /** {@code putSoul} 이 어느 profile 에 무엇을 넘겼는지다. */
    public record SoulWrite(String profile, String content) {
    }

    /** {@code putEnv} 가 어느 profile 의 어느 key 를 썼는지다. 값은 {@link #env(String)} 로 본다. */
    public record EnvWrite(String profile, String key) {
    }


    @Override
    public boolean profileExists(String name) {
        return env.containsKey(name);
    }


    /** Control Plane 이 만들지 않은 profile 이 이미 있는 상태로 둔다. */
    public void seedProfile(String name) {
        env.put(name, new LinkedHashMap<>());
    }


    @Override
    public void createProfile(String name, String mcpToken) {
        createBare(name);
        // 대시보드 plugin 처럼 만들기 요청의 토큰을 .env 에 넣는다. 다른 env 쓰기와 달리 envWrites 에는 남지 않는다.
        env.get(name).put("MCP_FOS_ASSISTANT_API_KEY", mcpToken);
        if (lateCreateFailure != null) {
            throw lateCreateFailure.get();
        }
    }


    private void createBare(String name) {
        if (createFailure != null) {
            throw createFailure.get();
        }
        if (env.containsKey(name)) {
            throw nameTaken();
        }
        createdProfiles.add(name);
        env.put(name, new LinkedHashMap<>());
    }


    @Override
    public void putEnv(String profile, String key, String value) {
        if (putEnvFailure != null) {
            throw putEnvFailure.get();
        }
        envWrites.add(new EnvWrite(profile, key));
        env.computeIfAbsent(profile, ignored -> new LinkedHashMap<>()).put(key, value);
    }


    @Override
    public void deleteProfile(String name) {
        if (deleteFailure != null) {
            throw deleteFailure.get();
        }
        deletedProfiles.add(name);
        env.remove(name);
    }


    @Override
    public SoulDocument readSoul(String profileName) {
        if (readSoulFailure != null) {
            throw readSoulFailure.get();
        }
        String content = souls.get(profileName);
        return content == null ? new SoulDocument("", false) : new SoulDocument(content, true);
    }


    @Override
    public void putSoul(String profileName, String content) {
        if (putSoulFailure != null) {
            throw putSoulFailure.get();
        }
        soulWrites.add(new SoulWrite(profileName, content));
        souls.put(profileName, content);
    }


    public void failOnCreate(Supplier<RuntimeException> failure) {
        this.createFailure = failure;
    }


    /** Hermes 는 profile 을 만들었지만 부른 쪽은 응답을 받지 못한 경우다. */
    public void failAfterCreate(Supplier<RuntimeException> failure) {
        this.lateCreateFailure = failure;
    }


    /** 이름이 이미 쓰인다는 Hermes 의 거절이다. */
    public static HermesRequestRejected nameTaken() {
        return new HermesRequestRejected(ErrorCode.HERMES_PROFILE_EXISTS, "already taken", 400, null);
    }


    public void failOnPutEnv(Supplier<RuntimeException> failure) {
        this.putEnvFailure = failure;
    }


    public void failOnDelete(Supplier<RuntimeException> failure) {
        this.deleteFailure = failure;
    }


    public void failOnReadSoul(Supplier<RuntimeException> failure) {
        this.readSoulFailure = failure;
    }


    public void failOnPutSoul(Supplier<RuntimeException> failure) {
        this.putSoulFailure = failure;
    }


    /** 그 profile 의 {@code SOUL.md} 를 이 대역이 갖고 있는 상태로 둔다. */
    public void seedSoul(String profile, String content) {
        souls.put(profile, content);
    }


    /** {@code putSoul} 이 불린 순서대로의 기록이다. 불리지 않았으면 비어 있다. */
    public List<SoulWrite> soulWrites() {
        return List.copyOf(soulWrites);
    }


    /** 되돌린 뒤 같은 이름으로 다시 만드는 것을 검사할 때 쓴다. 기록은 그대로 둔다. */
    public void stopFailing() {
        this.createFailure = null;
        this.lateCreateFailure = null;
        this.putEnvFailure = null;
        this.deleteFailure = null;
        this.readSoulFailure = null;
        this.putSoulFailure = null;
    }


    public List<String> createdProfiles() {
        return List.copyOf(createdProfiles);
    }


    public List<String> deletedProfiles() {
        return List.copyOf(deletedProfiles);
    }


    /** {@code putEnv} 가 성공한 호출을 불린 순서대로 담는다. 실패한 호출은 담지 않는다. */
    public List<EnvWrite> envWrites() {
        return List.copyOf(envWrites);
    }


    /** 그 profile 의 {@code .env} 에 들어간 것이다. 아직 만든 적이 없으면 비어 있다. */
    public Map<String, String> env(String profile) {
        return Map.copyOf(env.getOrDefault(profile, Map.of()));
    }
}
