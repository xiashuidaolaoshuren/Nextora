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

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiProblem> resourceNotFound(ResourceNotFoundException ex, HttpServletRequest request) {
        return validationOrProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", request.getRequestURI(), null);
    }

    @ExceptionHandler(ValidationFailure.class)
    public ResponseEntity<ApiProblem> validation(ValidationFailure ex, HttpServletRequest request) {
        return validationOrProblem(
                HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", request.getRequestURI(), ex.errors());
    }

    @ExceptionHandler(RequestFailure.class)
    public ResponseEntity<ApiProblem> requestFailure(RequestFailure ex, HttpServletRequest request) {
        return problem(ex.status(), ex.code(), request.getRequestURI());
    }

    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiProblem> uploadTooLarge(HttpServletRequest request) {
        return problem(HttpStatus.PAYLOAD_TOO_LARGE, "CV_TOO_LARGE", request.getRequestURI());
    }

    @ExceptionHandler(org.springframework.web.multipart.MultipartException.class)
    public ResponseEntity<ApiProblem> invalidMultipart(HttpServletRequest request) {
        return validationOrProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", request.getRequestURI(),
                java.util.List.of(new FieldError("file", "INVALID_MULTIPART")));
    }

    @ExceptionHandler(ForbiddenInteractionException.class)
    public ResponseEntity<ApiProblem> forbidden(HttpServletRequest request) {
        return validationOrProblem(
                HttpStatus.FORBIDDEN, "INTERACTION_REQUIRED", request.getRequestURI(), null);
    }

    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<ApiProblem> conflict(ConflictException ex, HttpServletRequest request) {
        var body = new ApiProblem(
                "about:blank",
                HttpStatus.CONFLICT.getReasonPhrase(),
                HttpStatus.CONFLICT.value(),
                ex.code(),
                request.getRequestURI(),
                null,
                ex.currentStatus(),
                ex.statusRevision());
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(body);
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
        return validationOrProblem(status, code, instance, null);
    }

    private static ResponseEntity<ApiProblem> validationOrProblem(
            HttpStatus status, String code, String instance, java.util.List<FieldError> errors) {
        var body = new ApiProblem("about:blank", status.getReasonPhrase(), status.value(), code, instance, errors);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }
}
