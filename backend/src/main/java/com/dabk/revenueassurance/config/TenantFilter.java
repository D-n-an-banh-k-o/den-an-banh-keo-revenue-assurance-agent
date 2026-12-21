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
import org.springframework.beans.factory.annotation.Value;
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
    private final boolean requireJwt;

    public TenantFilter(
            ObjectMapper objectMapper,
            @Value("${app.auth.require-jwt:true}") boolean requireJwt) {
        this.objectMapper = objectMapper;
        this.requireJwt = requireJwt;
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
        String servletPath = request.getServletPath();
        boolean isApiPath = (rawUri != null && rawUri.startsWith("/api"))
                || (servletPath != null && servletPath.startsWith("/api"));
        if (!isApiPath) {
            filterChain.doFilter(request, response);
            return;
        }

        String rawHeader = request.getHeader(ACTIVE_MERCHANT_HEADER);
        String activeMerchantId = rawHeader == null ? "" : rawHeader.strip();

        if ((rawUri != null && containsPathBypassAttempt(rawUri))
                || (servletPath != null && containsPathBypassAttempt(servletPath))) {
            writeForbidden(
                    response,
                    activeMerchantId,
                    "INVALID_PATH",
                    "403 Forbidden: Đường dẫn truy vấn merchant không hợp lệ hoặc có dấu hiệu vượt kiểm soát tenant."
            );
            return;
        }

        String effectiveUri = (rawUri != null && rawUri.startsWith("/api/merchants"))
                ? rawUri
                : (servletPath != null && servletPath.startsWith("/api/merchants") ? servletPath : null);
        if (effectiveUri == null) {
            filterChain.doFilter(request, response);
            return;
        }

        Matcher matcher = MERCHANT_PATH_PATTERN.matcher(effectiveUri);
        if (!matcher.matches()) {
            filterChain.doFilter(request, response);
            return;
        }

        // Cross-check servletPath if both look like /api/merchants/{id} to guard against normalization drift
        if (servletPath != null && servletPath.startsWith("/api/merchants")) {
            Matcher servletMatcher = MERCHANT_PATH_PATTERN.matcher(servletPath);
            if (!servletMatcher.matches() || !servletMatcher.group(1).equals(matcher.group(1))) {
                writeForbidden(
                        response,
                        activeMerchantId,
                        "INVALID_PATH",
                        "403 Forbidden: Đường dẫn truy vấn merchant không đồng nhất hoặc có dấu hiệu vượt kiểm soát tenant."
                );
                return;
            }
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

        if (requestedMerchantId.isEmpty()) {
            writeForbidden(response, activeMerchantId, requestedMerchantId,
                    "403 Forbidden: Mã merchant trên đường dẫn không hợp lệ.");
            return;
        }
        // In strict JWT mode, header is optional; if explicitly supplied, it still must match path merchantId.
        // In legacy test mode (require-jwt=false), header X-Active-Merchant-Id is strictly mandatory.
        if (!requireJwt) {
            if (activeMerchantId.isEmpty() || !activeMerchantId.equals(requestedMerchantId)) {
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
        } else if (!activeMerchantId.isEmpty() && !activeMerchantId.equals(requestedMerchantId)) {
            writeForbidden(
                    response,
                    activeMerchantId,
                    requestedMerchantId,
                    "403 Forbidden: Truy cập chéo bị chặn. Header X-Active-Merchant-Id ("
                            + activeMerchantId + ") không khớp merchant đang truy vấn (" + requestedMerchantId + ")."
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
                || lower.contains("%2e")
                || lower.contains("%2f")
                || lower.contains("%5c")
                || lower.contains("%25")
                || lower.contains("\\")
                || lower.contains("%00")) {
            return true;
        }
        // Reject percent-encoding inside the /api/<resource> prefix (e.g. /api/%6derchants/...)
        if (lower.startsWith("/api/")) {
            String afterApi = lower.substring("/api/".length());
            int nextSlash = afterApi.indexOf('/');
            String firstSegment = nextSlash >= 0 ? afterApi.substring(0, nextSlash) : afterApi;
            if (firstSegment.contains("%")) {
                return true;
            }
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
