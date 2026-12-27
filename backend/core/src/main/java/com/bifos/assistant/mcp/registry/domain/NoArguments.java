package com.bifos.assistant.mcp.registry.domain;

/** 인자를 받지 않는 도구의 인자다. 칸이 든 인자를 보내면 인자 오류다. */
public record NoArguments() {
    public static final NoArguments NONE = new NoArguments();
}
