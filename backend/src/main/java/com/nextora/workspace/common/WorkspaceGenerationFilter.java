package com.nextora.workspace.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** Captures the workspace generation before request body parsing so a delayed request cannot enter a reset. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class WorkspaceGenerationFilter extends OncePerRequestFilter {
    private static final String API = "/api/v1";

    private final OwnerWorkGate gate;

    public WorkspaceGenerationFilter(OwnerWorkGate gate) {
        this.gate = gate;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (!path.startsWith(API + "/")) return true;
        if ("OPTIONS".equals(request.getMethod())) return true;
        return "GET".equals(request.getMethod()) && (
                path.equals(API + "/workspace")
                        || path.equals(API + "/workspace/delete-all")
                        || path.equals(API + "/openapi.yaml")
                        || path.equals(API + "/confirmations/session"));
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        OwnerWorkGate.WorkspaceState state = gate.state();
        RequestGeneration.set(new RequestGeneration.Stamp(state.generation(), state.purgePending()));
        try {
            chain.doFilter(request, response);
        } finally {
            RequestGeneration.clear();
        }
    }
}
