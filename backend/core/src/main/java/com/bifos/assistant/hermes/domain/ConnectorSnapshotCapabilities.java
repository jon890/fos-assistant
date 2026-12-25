package com.bifos.assistant.hermes.domain;

/** 원고 snapshot 을 선언한 플러그인이 켠 단계다. {@code compile} 은 늘 켜져 있고 {@code start} 와 {@code status} 는 함께 켜진다. */
public record ConnectorSnapshotCapabilities(boolean compile, boolean start, boolean status) {
}
