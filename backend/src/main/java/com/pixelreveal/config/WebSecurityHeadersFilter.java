package com.pixelreveal.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class WebSecurityHeadersFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String method = request.getMethod();
        if (!"GET".equalsIgnoreCase(method) && !"HEAD".equalsIgnoreCase(method) && !"OPTIONS".equalsIgnoreCase(method)) {
            String site = request.getHeader("Sec-Fetch-Site");
            // same-site: Vite (e.g. :5174/:5175) → API (:3847) on 127.0.0.1/localhost
            if (site != null
                    && !"same-origin".equalsIgnoreCase(site)
                    && !"same-site".equalsIgnoreCase(site)
                    && !"none".equalsIgnoreCase(site)) {
                response.sendError(HttpServletResponse.SC_FORBIDDEN, "Cross-site state-changing requests are not allowed");
                return;
            }
        }
        filterChain.doFilter(request, response);
    }
}
