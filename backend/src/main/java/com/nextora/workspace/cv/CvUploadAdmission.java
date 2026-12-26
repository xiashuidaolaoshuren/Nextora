package com.nextora.workspace.cv;

import com.nextora.workspace.common.api.RequestFailure;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

import java.io.IOException;
import java.util.concurrent.Semaphore;

/** Cap in-memory multipart requests before Spring resolves the parts. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class CvUploadAdmission extends OncePerRequestFilter {
    private final Semaphore slots = new Semaphore(2);
    private final HandlerExceptionResolver problems;

    CvUploadAdmission(@Qualifier("handlerExceptionResolver") HandlerExceptionResolver problems) {
        this.problems = problems;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // Also bound malformed multipart requests which will not resolve to the CV controller.
        String type = request.getContentType();
        return type == null || !type.regionMatches(true, 0, "multipart/", 0, 10);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!slots.tryAcquire()) {
            problems.resolveException(request, response, null,
                    new RequestFailure(HttpStatus.SERVICE_UNAVAILABLE, "CV_BUSY"));
            return;
        }
        try {
            chain.doFilter(request, response);
        } finally {
            slots.release();
        }
    }
}
