package com.dabk.revenueassurance.config;

import com.dabk.revenueassurance.domain.dto.TenantForbiddenErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Enforces strict Tenant Isolation on /api/merchants/{merchantId}/** endpoints by verifying that
 * header X-Active-Merchant-Id is present and matches the requested path merchantId (403 otherwise).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class TenantFilter extends OncePerRequestFilter {

    public static final String ACTIVE_MERCHANT_HEADER = "X-Active-Merchant-Id";
    private static final Pattern MERCHANT_PATH_PATTERN = Pattern.compile("^/api/merchants/([^/]+)(?:/.*)?$");

    private final ObjectMapper objectMapper;

    public TenantFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        String path = request.getRequestURI();
        Matcher matcher = MERCHANT_PATH_PATTERN.matcher(path);
        if (!matcher.matches()) {
            filterChain.doFilter(request, response);
            return;
        }

        String requestedMerchantId = URLDecoder.decode(matcher.group(1), StandardCharsets.UTF_8).strip();
        String rawHeader = request.getHeader(ACTIVE_MERCHANT_HEADER);
        String activeMerchantId = rawHeader == null ? "" : rawHeader.strip();

        if (activeMerchantId.isEmpty() || !activeMerchantId.equals(requestedMerchantId)) {
            TenantForbiddenErrorResponse errorPayload = new TenantForbiddenErrorResponse(
                    HttpStatus.FORBIDDEN.value(),
                    "TENANT_ISOLATION_403",
                    "403 Forbidden: Truy cập chéo bị chặn. Header X-Active-Merchant-Id ("
                            + (activeMerchantId.isEmpty() ? "MISSING" : activeMerchantId)
                            + ") không khớp merchant đang truy vấn (" + requestedMerchantId + ").",
                    activeMerchantId,
                    requestedMerchantId
            );
            response.setStatus(HttpStatus.FORBIDDEN.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            objectMapper.writeValue(response.getWriter(), errorPayload);
            return;
        }

        filterChain.doFilter(request, response);
    }
}
