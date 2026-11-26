package com.nextora.workspace.common.api;

import com.nextora.workspace.web.SpaShell;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.io.IOException;
import java.util.Optional;

@ControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ProblemMapper {

    private final SpaShell shell;

    public ProblemMapper(SpaShell shell) {
        this.shell = shell;
    }

    @ExceptionHandler({NoHandlerFoundException.class, NoResourceFoundException.class})
    public ResponseEntity<?> notFound(Exception ex, HttpServletRequest request) throws IOException {
        String path = request.getRequestURI();
        if (path.startsWith("/api/")) {
            return problem(HttpStatus.NOT_FOUND, "NOT_FOUND", path);
        }
        if (isPageRequest(request)) {
            Optional<String> html = shell.html();
            if (html.isPresent()) {
                // Unknown page: the shell renders its own "Page not found" screen, with status 404.
                return ResponseEntity.status(HttpStatus.NOT_FOUND).contentType(MediaType.TEXT_HTML).body(html.get());
            }
        }
        return ResponseEntity.notFound().build();
    }

    /** A browser asking for an address that is not a file: no asset path, no file extension, HTML accepted. */
    private static boolean isPageRequest(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path.startsWith("/assets/")) {
            return false;
        }
        String lastSegment = path.substring(path.lastIndexOf('/') + 1);
        if (lastSegment.contains(".")) {
            return false;
        }
        String accept = request.getHeader("Accept");
        return accept != null && accept.contains(MediaType.TEXT_HTML_VALUE);
    }

    private static ResponseEntity<ApiProblem> problem(HttpStatus status, String code, String instance) {
        var body = new ApiProblem("about:blank", status.getReasonPhrase(), status.value(), code, instance);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }
}
