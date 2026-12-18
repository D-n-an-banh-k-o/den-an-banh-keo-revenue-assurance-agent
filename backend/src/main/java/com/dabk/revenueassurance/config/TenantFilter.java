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
import java.util.Locale;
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
 * Hardened against path obfuscation (.., //, ;, %2f, %5c, malformed % sequences).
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

        String rawUri = request.getRequestURI();
        if (rawUri == null || !rawUri.startsWith("/api/merchants")) {
            filterChain.doFilter(request, response);
            return;
        }

        String rawHeader = request.getHeader(ACTIVE_MERCHANT_HEADER);
        String activeMerchantId = rawHeader == null ? "" : rawHeader.strip();

        if (containsPathBypassAttempt(rawUri)) {
            writeForbidden(
                    response,
                    activeMerchantId,
                    "INVALID_PATH",
                    "403 Forbidden: Đường dẫn truy vấn merchant không hợp lệ hoặc có dấu hiệu vượt kiểm soát tenant."
            );
            return;
        }

        Matcher matcher = MERCHANT_PATH_PATTERN.matcher(rawUri);
        if (!matcher.matches()) {
            filterChain.doFilter(request, response);
            return;
        }

        String requestedMerchantId;
        try {
            requestedMerchantId = URLDecoder.decode(matcher.group(1), StandardCharsets.UTF_8).strip();
        } catch (IllegalArgumentException ex) {
            writeForbidden(
                    response,
                    activeMerchantId,
                    "MALFORMED_MERCHANT_ID",
                    "403 Forbidden: Mã merchant trên đường dẫn không hợp lệ."
            );
            return;
        }

        if (requestedMerchantId.isEmpty() || activeMerchantId.isEmpty() || !activeMerchantId.equals(requestedMerchantId)) {
            writeForbidden(
                    response,
                    activeMerchantId,
                    requestedMerchantId,
                    "403 Forbidden: Truy cập chéo bị chặn. Header X-Active-Merchant-Id ("
                            + (activeMerchantId.isEmpty() ? "MISSING" : activeMerchantId)
                            + ") không khớp merchant đang truy vấn (" + requestedMerchantId + ")."
            );
            return;
        }

        filterChain.doFilter(request, response);
    }

    private boolean containsPathBypassAttempt(String rawUri) {
        String lower = rawUri.toLowerCase(Locale.ROOT);
        if (lower.contains("..")
                || lower.contains("//")
                || lower.contains(";")
                || lower.contains("%2f")
                || lower.contains("%5c")
                || lower.contains("\\")
                || lower.contains("%00")) {
            return true;
        }
        // Reject malformed percent-encoding (e.g. %ZZ or trailing %)
        for (int i = 0; i < rawUri.length(); i++) {
            if (rawUri.charAt(i) == '%') {
                if (i + 2 >= rawUri.length()
                        || Character.digit(rawUri.charAt(i + 1), 16) < 0
                        || Character.digit(rawUri.charAt(i + 2), 16) < 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private void writeForbidden(
            HttpServletResponse response,
            String activeMerchantId,
            String requestedMerchantId,
            String message) throws IOException {
        TenantForbiddenErrorResponse errorPayload = new TenantForbiddenErrorResponse(
                HttpStatus.FORBIDDEN.value(),
                "TENANT_ISOLATION_403",
                message,
                activeMerchantId,
                requestedMerchantId
        );
        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getWriter(), errorPayload);
    }
}
