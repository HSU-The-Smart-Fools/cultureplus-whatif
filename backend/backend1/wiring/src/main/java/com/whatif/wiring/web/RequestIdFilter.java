package com.whatif.wiring.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 요청마다 request_id를 정한다(CONTRACT 8장 저장 경계와 배포, request_id 항목: null로 응답하지 않는다).
 * 들어온 X-Request-Id가 안전한 형식이면 그대로 쓰고, 아니면 REQ_ + UUID(32자)를 만든다.
 * 응답 헤더 X-Request-Id, 요청 속성 {@link #ATTRIBUTE}, 로그 MDC "request_id"에 넣는다.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {
    public static final String HEADER = "X-Request-Id";
    public static final String ATTRIBUTE = RequestIdFilter.class.getName() + ".requestId";
    public static final String MDC_KEY = "request_id";
    private static final Pattern SAFE = Pattern.compile("^[A-Za-z0-9_-]{1,100}$");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = resolve(request.getHeader(HEADER));
        request.setAttribute(ATTRIBUTE, id);
        response.setHeader(HEADER, id);
        MDC.put(MDC_KEY, id);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }

    static String resolve(String incoming) {
        if (incoming != null && SAFE.matcher(incoming).matches()) return incoming;
        return newId();
    }

    static String newId() {
        return "REQ_" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT);
    }

    /** 필터를 거치지 않은 경로(예: 필터 등록 전 오류)에서도 null을 내지 않는다. */
    public static String current(HttpServletRequest request) {
        Object v = request.getAttribute(ATTRIBUTE);
        if (v instanceof String s) return s;
        String id = newId();
        request.setAttribute(ATTRIBUTE, id);
        return id;
    }
}
