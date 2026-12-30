package com.example.blog.config;

import com.example.blog.common.exception.CommonErrorCode;
import com.example.blog.common.result.Result;
import com.example.blog.contribution.service.AuthorService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** 投稿令牌仅能访问作者 API，网页写入仍校验会话和 CSRF，管理员独占发布和 AI 权限。 */
@Configuration
@RequiredArgsConstructor
class SecurityConfig {
    private final ObjectMapper objectMapper;

    @Bean
    UserDetailsService accounts(Administrator administrator, AuthorService authors) {
        return username -> administrator.needsSetup() || "admin".equals(username)
                ? administrator.loadUserByUsername(username) : authors.loadAuthor(username);
    }

    /** 仅带 Authorization 的作者接口走无状态认证，不读取或回退到浏览器会话。 */
    @Bean
    @Order(1)
    SecurityFilterChain tokenSecurity(HttpSecurity http, AuthorService authors) throws Exception {
        RequestMatcher api = PathPatternRequestMatcher.withDefaults().matcher("/api/author/**");
        return http.securityMatcher(request -> api.matches(request) && request.getHeader("Authorization") != null)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.disable())
                .addFilterBefore((request, response, chain) -> {
                    String header = ((HttpServletRequest) request).getHeader("Authorization");
                    String username = authors.authenticateToken(header);
                    if (username == null) {
                        sendError((HttpServletResponse) response, CommonErrorCode.UNAUTHORIZED);
                        return;
                    }
                    SecurityContext context = SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(username, null,
                            AuthorityUtils.createAuthorityList("ROLE_AUTHOR")));
                    SecurityContextHolder.setContext(context);
                    chain.doFilter(request, response);
                }, AnonymousAuthenticationFilter.class)
                .authorizeHttpRequests(access -> access.anyRequest().hasRole("AUTHOR"))
                .build();
    }

    @Bean
    BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    SecurityFilterChain blogSecurity(HttpSecurity http, AuthorService authors) throws Exception {
        PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
        RequestMatcher api = paths.matcher("/api/**");
        RequestMatcher authorArea = new OrRequestMatcher(paths.matcher("/author/**"), paths.matcher("/api/author/**"));
        LoginUrlAuthenticationEntryPoint login = new LoginUrlAuthenticationEntryPoint("/admin/login");
        SavedRequestAwareAuthenticationSuccessHandler adminLogin = new SavedRequestAwareAuthenticationSuccessHandler();
        adminLogin.setDefaultTargetUrl("/admin");
        return http.authorizeHttpRequests(access -> access
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/admin/login", "/admin/setup").permitAll()
                        .requestMatchers(authorArea).hasRole("AUTHOR")
                        .requestMatchers("/admin", "/admin/**", "/api/**").hasRole("ADMIN")
                        .anyRequest().permitAll())
                .addFilterBefore((request, response, chain) -> {
                    Authentication loginUser = SecurityContextHolder.getContext().getAuthentication();
                    HttpServletRequest httpRequest = (HttpServletRequest) request;
                    if (authorArea.matches(httpRequest) && isAuthor(loginUser)
                            && !authors.isCurrent(loginUser.getPrincipal())) {
                        new SecurityContextLogoutHandler().logout(httpRequest, (HttpServletResponse) response, loginUser);
                    }
                    chain.doFilter(request, response);
                }, AnonymousAuthenticationFilter.class)
                .formLogin(form -> form.loginPage("/admin/login")
                        .successHandler((request, response, user) -> {
                            if (isAuthor(user)) {
                                response.sendRedirect("/author");
                            } else {
                                adminLogin.onAuthenticationSuccess(request, response, user);
                            }
                        })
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

    private boolean isAuthor(Authentication user) {
        return user != null && user.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_AUTHOR".equals(authority.getAuthority()));
    }

    private void sendError(HttpServletResponse response, CommonErrorCode error) throws IOException {
        response.setStatus(error.getHttpStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(), Result.failure(error));
    }
}
