package com.dabk.revenueassurance.api;

import com.dabk.revenueassurance.domain.dto.ApiErrorResponse;
import com.dabk.revenueassurance.domain.dto.TenantForbiddenErrorResponse;
import com.dabk.revenueassurance.domain.exception.ApprovalConflictException;
import com.dabk.revenueassurance.domain.exception.BadRequestException;
import com.dabk.revenueassurance.domain.exception.ConsentRequiredException;
import com.dabk.revenueassurance.domain.exception.ResourceNotFoundException;
import com.dabk.revenueassurance.domain.exception.TenantForbiddenException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/**
 * Unifies security and validation error payloads across all controllers so cross-tenant
 * order lookups, Maker-Checker 409 conflicts, and Consent gates always return structured JSON.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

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

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleUnreadableJson(HttpMessageNotReadableException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new ApiErrorResponse(
                HttpStatus.BAD_REQUEST.value(),
                "BAD_REQUEST_400",
                "Payload JSON không hợp lệ hoặc sai định dạng dữ liệu.",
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
