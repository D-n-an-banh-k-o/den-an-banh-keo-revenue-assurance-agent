package com.dabk.revenueassurance.config;

import com.dabk.revenueassurance.domain.dto.ApiErrorResponse;
import com.dabk.revenueassurance.domain.dto.TenantForbiddenErrorResponse;
import com.dabk.revenueassurance.domain.exception.UnauthorizedException;
import com.dabk.revenueassurance.security.AuthPrincipal;
import com.dabk.revenueassurance.security.JwtAuthFilter;
import com.dabk.revenueassurance.security.JwtTokenService;
import com.dabk.revenueassurance.service.AuthService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * Configures Stateless JWT SecurityFilterChain and enables @PreAuthorize RBAC + Tenant checks.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private static final Pattern MERCHANT_URI = Pattern.compile("^/api/merchants/([^/]+)(?:/.*)?$");

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtTokenService jwtTokenService,
            AuthService authService,
            ObjectMapper objectMapper,
            @Value("${app.auth.require-jwt:true}") boolean requireJwt) throws Exception {
        JwtAuthFilter jwtAuthFilter = new JwtAuthFilter(jwtTokenService, authService, requireJwt);

        http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(
                                "/api/auth/login",
                                "/api/auth/register",
                                "/api/auth/refresh",
                                "/api/health",
                                "/api/discovery/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html",
                                "/v3/api-docs/**",
                                "/error"
                        ).permitAll()
                        .anyRequest().authenticated()
                )
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((req, res, authEx) -> writeUnauthorized(req, res, objectMapper))
                        .accessDeniedHandler((req, res, deniedEx) -> writeForbidden(req, res, objectMapper))
                )
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    private void writeUnauthorized(
            HttpServletRequest req,
            HttpServletResponse res,
            ObjectMapper objectMapper) throws IOException {
        Object attr = req.getAttribute(JwtAuthFilter.AUTH_ERROR_ATTR);
        String code = "UNAUTHORIZED_401";
        String message = "401 Unauthorized: Vui lòng đăng nhập hoặc làm mới phiên JWT.";
        if (attr instanceof UnauthorizedException uex) {
            code = uex.getCode();
            message = uex.getMessage();
        }
        res.setStatus(HttpStatus.UNAUTHORIZED.value());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(res.getWriter(), new ApiErrorResponse(
                HttpStatus.UNAUTHORIZED.value(), code, message, null, null, null));
    }

    private void writeForbidden(
            HttpServletRequest req,
            HttpServletResponse res,
            ObjectMapper objectMapper) throws IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String activeMerchantId = "";
        String role = "";
        if (auth != null && auth.getPrincipal() instanceof AuthPrincipal p) {
            activeMerchantId = p.merchantId();
            role = p.role();
        }
        Matcher m = req.getRequestURI() != null ? MERCHANT_URI.matcher(req.getRequestURI()) : null;
        if (m != null && m.matches() && !activeMerchantId.equals(m.group(1))) {
            String requested = m.group(1);
            res.setStatus(HttpStatus.FORBIDDEN.value());
            res.setContentType(MediaType.APPLICATION_JSON_VALUE);
            res.setCharacterEncoding(StandardCharsets.UTF_8.name());
            objectMapper.writeValue(res.getWriter(), new TenantForbiddenErrorResponse(
                    403,
                    "TENANT_ISOLATION_403",
                    "403 Forbidden: Truy cập chéo bị chặn. Tài khoản thuộc " + activeMerchantId
                            + ", không được truy cập " + requested + ".",
                    activeMerchantId,
                    requested
            ));
            return;
        }
        res.setStatus(HttpStatus.FORBIDDEN.value());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(res.getWriter(), new ApiErrorResponse(
                403,
                "ROLE_FORBIDDEN_403",
                "403 Forbidden: Vai trò (" + role + ") không có quyền thực hiện thao tác này.",
                activeMerchantId,
                null,
                null
        ));
    }
}
