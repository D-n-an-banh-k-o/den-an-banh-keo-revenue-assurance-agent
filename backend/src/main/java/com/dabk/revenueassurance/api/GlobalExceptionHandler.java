package com.dabk.revenueassurance.api;

import com.dabk.revenueassurance.domain.dto.ApiErrorResponse;
import com.dabk.revenueassurance.domain.dto.TenantForbiddenErrorResponse;
import com.dabk.revenueassurance.domain.exception.ApprovalConflictException;
import com.dabk.revenueassurance.domain.exception.BadRequestException;
import com.dabk.revenueassurance.domain.exception.ConsentRequiredException;
import com.dabk.revenueassurance.domain.exception.ResourceNotFoundException;
import com.dabk.revenueassurance.domain.exception.TenantForbiddenException;
import com.dabk.revenueassurance.domain.exception.UnauthorizedException;
import com.dabk.revenueassurance.security.AuthPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/**
 * Unifies security and validation error payloads across all controllers so cross-tenant
 * order lookups, Maker-Checker 409 conflicts, and Consent gates always return structured JSON.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<ApiErrorResponse> handleUnauthorized(UnauthorizedException ex) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(new ApiErrorResponse(
                HttpStatus.UNAUTHORIZED.value(),
                ex.getCode(),
                ex.getMessage(),
                null,
                null,
                null
        ));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<?> handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String activeMerchantId = "";
        String role = "";
        if (auth != null && auth.getPrincipal() instanceof AuthPrincipal p) {
            activeMerchantId = p.merchantId();
            role = p.role();
        }
        String uri = request.getRequestURI();
        if (uri != null) {
            Matcher m = Pattern.compile("^/api/merchants/([^/]+)(?:/.*)?$").matcher(uri);
            if (m.matches() && !activeMerchantId.equals(m.group(1))) {
                String requested = m.group(1);
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new TenantForbiddenErrorResponse(
                        403,
                        "TENANT_ISOLATION_403",
                        "403 Forbidden: Truy cập chéo bị chặn. Tài khoản thuộc " + activeMerchantId
                                + ", không được truy cập " + requested + ".",
                        activeMerchantId,
                        requested
                ));
            }
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ApiErrorResponse(
                HttpStatus.FORBIDDEN.value(),
                "ROLE_FORBIDDEN_403",
                "403 Forbidden: Vai trò hiện tại (" + role + ") không có quyền thực hiện thao tác này.",
                activeMerchantId,
                null,
                null
        ));
    }

    @ExceptionHandler(TenantForbiddenException.class)
    public ResponseEntity<TenantForbiddenErrorResponse> handleTenantForbidden(TenantForbiddenException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new TenantForbiddenErrorResponse(
                HttpStatus.FORBIDDEN.value(),
                "TENANT_ISOLATION_403",
                ex.getMessage(),
                ex.getActiveMerchantId(),
                ex.getRequestedMerchantId()
        ));
    }

    @ExceptionHandler(ConsentRequiredException.class)
    public ResponseEntity<ApiErrorResponse> handleConsentRequired(ConsentRequiredException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ApiErrorResponse(
                HttpStatus.FORBIDDEN.value(),
                "CONSENT_REQUIRED_403",
                ex.getMessage(),
                ex.getMerchantId(),
                null,
                null
        ));
    }

    @ExceptionHandler(ApprovalConflictException.class)
    public ResponseEntity<ApiErrorResponse> handleApprovalConflict(ApprovalConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiErrorResponse(
                HttpStatus.CONFLICT.value(),
                ex.getCode(),
                ex.getMessage(),
                ex.getMerchantId(),
                ex.getOrderId(),
                ex.getRequiredLevels()
        ));
    }

    @ExceptionHandler(BadRequestException.class)
    public ResponseEntity<ApiErrorResponse> handleBadRequest(BadRequestException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new ApiErrorResponse(
                HttpStatus.BAD_REQUEST.value(),
                "BAD_REQUEST_400",
                ex.getMessage(),
                null,
                null,
                null
        ));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ApiErrorResponse(
                HttpStatus.NOT_FOUND.value(),
                "NOT_FOUND_404",
                ex.getMessage(),
                null,
                null,
                null
        ));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiErrorResponse> handleResponseStatus(ResponseStatusException ex) {
        HttpStatus status = HttpStatus.resolve(ex.getStatusCode().value());
        int code = status != null ? status.value() : ex.getStatusCode().value();
        return ResponseEntity.status(code).body(new ApiErrorResponse(
                code,
                status == HttpStatus.FORBIDDEN ? "TENANT_ISOLATION_403" : "HTTP_" + code,
                ex.getReason() != null ? ex.getReason() : ex.getMessage(),
                null,
                null,
                null
        ));
    }
}
