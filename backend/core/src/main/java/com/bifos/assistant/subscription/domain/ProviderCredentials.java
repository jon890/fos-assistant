package com.bifos.assistant.subscription.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** 사용자 한 명의 개인 구독 토큰 항목들이다. 선언 id 마다 하나다. 바꾸는 메서드는 새 목록을 돌려준다. */
public record ProviderCredentials(List<ProviderCredential> items) {

    public ProviderCredentials {
        items = items == null ? List.of() : List.copyOf(items.stream().sorted(Comparator.comparing(ProviderCredential::provider)).toList());
        if (items.stream().map(ProviderCredential::provider).distinct().count() != items.size()) {
            throw new IllegalArgumentException("duplicate provider credential");
        }
    }


    public static ProviderCredentials empty() {
        return new ProviderCredentials(List.of());
    }


    public boolean isEmpty() {
        return items.isEmpty();
    }


    public Optional<ProviderCredential> find(String provider) {
        return items.stream().filter(item -> item.provider().equals(provider)).findFirst();
    }


    /** 같은 선언의 항목을 바꾸거나 더한다. */
    public ProviderCredentials put(ProviderCredential credential) {
        List<ProviderCredential> next = new ArrayList<>(without(credential.provider()).items());
        next.add(credential);
        return new ProviderCredentials(next);
    }


    public ProviderCredentials without(String provider) {
        return new ProviderCredentials(items.stream().filter(item -> !item.provider().equals(provider)).toList());
    }
}
