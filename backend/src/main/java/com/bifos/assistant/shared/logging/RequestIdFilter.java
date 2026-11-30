package com.bifos.assistant.shared.logging;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 요청 하나에 추적 번호를 붙여 그 요청을 처리하는 스레드의 로그에 {@value #MDC_KEY} 로 남긴다.
 *
 * <p>운영의 구조화 로그가 이 값을 칸으로 낸다. 번호는 서버가 만든다. 클라이언트가 보낸 헤더를 그대로 쓰면 로그에 임의 글을
 * 넣을 수 있어 받지 않는다. 다른 스레드로 넘긴 일(SSE 전송, 백그라운드 작업)에는 이어지지 않는다.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    static final String MDC_KEY = "request_id";


    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        MDC.put(MDC_KEY, UUID.randomUUID().toString());
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }
}
