package cn.workshop;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.List;
import org.apache.catalina.filters.RateLimitFilter;
import org.apache.catalina.util.ExactRateLimiter;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class WebSecurity {
    @Bean FilterRegistrationBean<RateLimitFilter> loginRateLimit() {
        var filter = new RateLimitFilter();
        filter.setBucketDuration(60);
        filter.setBucketRequests(60);
        filter.setRateLimitClassName(ExactRateLimiter.class.getName());
        var registration = new FilterRegistrationBean<>(filter);
        registration.addUrlPatterns("/api/login");
        registration.setOrder(-110);
        return registration;
    }
    @Bean SecurityFilterChain access(HttpSecurity http, CredentialStore store) throws Exception {
        http.securityContext(c -> c.securityContextRepository(new NullSecurityContextRepository()))
            .requestCache(c -> c.disable()).formLogin(c -> c.disable()).httpBasic(c -> c.disable()).logout(c -> c.disable())
            .exceptionHandling(c -> c
                .authenticationEntryPoint((req,res,e) -> error(res,401,"请先登录"))
                .accessDeniedHandler((req,res,e) -> error(res,403,"操作未获授权，请刷新页面或先修改初始密码")))
            .authorizeHttpRequests(c -> c
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers(HttpMethod.GET,"/","/index.html","/assets/**","/favicon.ico","/api/csrf","/api/login-options").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/login").permitAll()
                .requestMatchers("/api/me","/api/password","/api/logout").authenticated()
                .requestMatchers("/api/**").hasAuthority("WORKSPACE")
                .anyRequest().denyAll())
            .addFilterBefore(new SessionIdentity(store), AnonymousAuthenticationFilter.class);
        return http.build();
    }

    private static void error(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"message\":\"" + message + "\"}");
    }

    private static class SessionIdentity extends OncePerRequestFilter {
        private final CredentialStore store;
        SessionIdentity(CredentialStore store) { this.store = store; }

        @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain next)
                throws ServletException, IOException {
            var session = request.getSession(false);
            if (session != null && session.getAttribute("user") instanceof String code) {
                var state = store.status(code);
                if (state != null && state.enabled() && Long.valueOf(state.revision()).equals(session.getAttribute("revision"))) {
                    var authority = new SimpleGrantedAuthority(state.mustChange() ? "CHANGE_PASSWORD" : "WORKSPACE");
                    var context = SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(state, null, List.of(authority)));
                    SecurityContextHolder.setContext(context);
                } else {
                    session.invalidate();
                }
            }
            next.doFilter(request,response);
        }
    }
}
