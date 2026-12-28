package com.example.blog.config;

import com.example.blog.common.exception.CommonErrorCode;
import com.example.blog.common.result.Result;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** 公开只读页面，所有写入和 AI 请求均使用管理员会话与 CSRF 令牌。 */
@Configuration
@RequiredArgsConstructor
class SecurityConfig {
    private final ObjectMapper objectMapper;

    @Bean
    BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    SecurityFilterChain blogSecurity(HttpSecurity http) throws Exception {
        RequestMatcher api = PathPatternRequestMatcher.withDefaults().matcher("/api/**");
        LoginUrlAuthenticationEntryPoint login = new LoginUrlAuthenticationEntryPoint("/admin/login");
        return http.authorizeHttpRequests(access -> access
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/admin/login", "/admin/setup").permitAll()
                        .requestMatchers("/admin", "/admin/**", "/api/**").hasRole("ADMIN")
                        .anyRequest().permitAll())
                .formLogin(form -> form.loginPage("/admin/login").defaultSuccessUrl("/admin")
                        .failureUrl("/admin/login?error"))
                .logout(logout -> logout.logoutUrl("/admin/logout").logoutSuccessUrl("/"))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, cause) -> {
                            if (api.matches(request)) {
                                sendError(response, CommonErrorCode.UNAUTHORIZED);
                            } else {
                                login.commence(request, response, cause);
                            }
                        })
                        .accessDeniedHandler((request, response, cause) -> {
                            if (api.matches(request)) {
                                sendError(response, CommonErrorCode.FORBIDDEN);
                            } else {
                                response.sendError(403);
                            }
                        }))
                .headers(headers -> headers.contentSecurityPolicy(policy -> policy.policyDirectives(
                        "default-src 'self'; img-src 'self' https:; object-src 'none'; base-uri 'none'; "
                                + "frame-ancestors 'none'; form-action 'self'")))
                .build();
    }

    private void sendError(HttpServletResponse response, CommonErrorCode error) throws IOException {
        response.setStatus(error.getHttpStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(), Result.failure(error));
    }
}
