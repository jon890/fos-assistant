package com.bifos.assistant.user.application.port;

/** 관리자가 끈 주소인지 답한다. {@code SignInPolicy} 가 허용 목록으로 답한다. */
public interface SignInRevocation {

    /** 그 주소가 꺼져 있는가. */
    boolean revoked(String email);
}
