package com.bifos.assistant.subscription.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * 사용자 한 명의 개인 구독 토큰 항목과 기다리는 로그인이다. 둘 다 선언 id 마다 하나다. 바꾸는 메서드는 새 값을 돌려준다.
 *
 * @param logins 기다리거나 연결하지 못하고 끝난 로그인. 토큰 항목이 없는 선언에도 있을 수 있다
 */
public record ProviderCredentials(List<ProviderCredential> items, List<PendingLogin> logins) {

    public ProviderCredentials {
        items = items == null ? List.of() : List.copyOf(items.stream().sorted(Comparator.comparing(ProviderCredential::provider)).toList());
        if (items.stream().map(ProviderCredential::provider).distinct().count() != items.size()) {
            throw new IllegalArgumentException("duplicate provider credential");
        }
        logins = logins == null ? List.of() : List.copyOf(logins.stream().sorted(Comparator.comparing(PendingLogin::provider)).toList());
        if (logins.stream().map(PendingLogin::provider).distinct().count() != logins.size()) {
            throw new IllegalArgumentException("duplicate pending login");
        }
    }


    /** 기다리는 로그인이 없는 값이다. */
    public ProviderCredentials(List<ProviderCredential> items) {
        this(items, List.of());
    }


    public static ProviderCredentials empty() {
        return new ProviderCredentials(List.of());
    }


    public boolean isEmpty() {
        return items.isEmpty() && logins.isEmpty();
    }


    public Optional<ProviderCredential> find(String provider) {
        return items.stream().filter(item -> item.provider().equals(provider)).findFirst();
    }


    /** 같은 선언의 항목을 바꾸거나 더한다. */
    public ProviderCredentials put(ProviderCredential credential) {
        List<ProviderCredential> next = new ArrayList<>(without(credential.provider()).items());
        next.add(credential);
        return new ProviderCredentials(next, logins);
    }


    public ProviderCredentials without(String provider) {
        return new ProviderCredentials(items.stream().filter(item -> !item.provider().equals(provider)).toList(), logins);
    }


    public Optional<PendingLogin> findLogin(String provider) {
        return logins.stream().filter(login -> login.provider().equals(provider)).findFirst();
    }


    /** 같은 선언의 로그인을 바꾸거나 더한다. */
    public ProviderCredentials putLogin(PendingLogin login) {
        List<PendingLogin> next = new ArrayList<>(withoutLogin(login.provider()).logins());
        next.add(login);
        return new ProviderCredentials(items, next);
    }


    public ProviderCredentials withoutLogin(String provider) {
        return new ProviderCredentials(items, logins.stream().filter(login -> !login.provider().equals(provider)).toList());
    }
}
