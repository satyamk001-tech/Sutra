package com.sutra.api.web;

import com.sutra.api.auth.AuthException;
import com.sutra.core.scheduler.InvalidScheduleException;
import com.sutra.core.scheduler.ScheduleNotFoundException;
import com.sutra.core.taskengine.InvalidRunStateException;
import com.sutra.core.taskengine.InvalidTaskStateException;
import com.sutra.core.taskengine.TaskNotFoundException;
import com.sutra.core.taskengine.WorkflowNotActiveException;
import com.sutra.core.taskengine.WorkflowRunNotFoundException;
import com.sutra.core.workflow.DuplicateWorkflowVersionException;
import com.sutra.core.workflow.InvalidWorkflowDefinitionException;
import com.sutra.core.workflow.WorkflowInUseException;
import com.sutra.core.workflow.WorkflowNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.net.URI;
import java.util.List;

/**
 * Translates domain and validation failures into RFC 9457 {@link ProblemDetail} responses.
 */
@RestControllerAdvice
public class SutraApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(SutraApiExceptionHandler.class);

    @ExceptionHandler(AuthException.class)
    ProblemDetail handleAuthException(AuthException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(ex.getStatus(), ex.getMessage());
        problem.setType(URI.create(ex.getProblemType()));
        problem.setTitle(ex.getTitle());
        return problem;
    }

    @ExceptionHandler(WorkflowInUseException.class)
    ProblemDetail handleWorkflowInUse(WorkflowInUseException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setType(URI.create("urn:sutra:problem:workflow-in-use"));
        problem.setTitle("Workflow has dependent runs or schedules");
        problem.setProperty("workflowId", ex.getWorkflowId().toString());
        return problem;
    }

    @ExceptionHandler(InvalidWorkflowDefinitionException.class)
    ProblemDetail handleInvalidWorkflow(InvalidWorkflowDefinitionException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
        problem.setType(URI.create("urn:sutra:problem:invalid-workflow-definition"));
        problem.setTitle("Invalid workflow definition");
        problem.setProperty("violations", ex.getViolations());
        return problem;
    }

    @ExceptionHandler(DuplicateWorkflowVersionException.class)
    ProblemDetail handleDuplicateWorkflowVersion(DuplicateWorkflowVersionException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setType(URI.create("urn:sutra:problem:duplicate-workflow-version"));
        problem.setTitle("Workflow version already exists");
        problem.setProperty("workflowName", ex.getWorkflowName());
        problem.setProperty("version", ex.getVersion());
        return problem;
    }

    @ExceptionHandler(WorkflowNotFoundException.class)
    ProblemDetail handleWorkflowNotFound(WorkflowNotFoundException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        problem.setType(URI.create("urn:sutra:problem:workflow-not-found"));
        problem.setTitle("Workflow not found");
        problem.setProperty("workflowId", ex.getWorkflowId().toString());
        return problem;
    }

    @ExceptionHandler(ScheduleNotFoundException.class)
    ProblemDetail handleScheduleNotFound(ScheduleNotFoundException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        problem.setType(URI.create("urn:sutra:problem:schedule-not-found"));
        problem.setTitle("Workflow schedule not found");
        problem.setProperty("scheduleId", ex.getScheduleId().toString());
        return problem;
    }

    @ExceptionHandler(InvalidScheduleException.class)
    ProblemDetail handleInvalidSchedule(InvalidScheduleException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
        problem.setType(URI.create("urn:sutra:problem:invalid-schedule"));
        problem.setTitle("Invalid workflow schedule");
        return problem;
    }

    @ExceptionHandler(WorkflowRunNotFoundException.class)
    ProblemDetail handleWorkflowRunNotFound(WorkflowRunNotFoundException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        problem.setType(URI.create("urn:sutra:problem:run-not-found"));
        problem.setTitle("Workflow run not found");
        problem.setProperty("runId", ex.getRunId().toString());
        return problem;
    }

    @ExceptionHandler(TaskNotFoundException.class)
    ProblemDetail handleTaskNotFound(TaskNotFoundException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        problem.setType(URI.create("urn:sutra:problem:task-not-found"));
        problem.setTitle("Task not found");
        problem.setProperty("taskId", ex.getTaskId().toString());
        return problem;
    }

    @ExceptionHandler(InvalidTaskStateException.class)
    ProblemDetail handleInvalidTaskState(InvalidTaskStateException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setType(URI.create("urn:sutra:problem:invalid-task-state"));
        problem.setTitle("Invalid task state for operation");
        problem.setProperty("taskId", ex.getTaskId().toString());
        problem.setProperty("currentStatus", ex.getCurrentStatus().name());
        return problem;
    }

    @ExceptionHandler(InvalidRunStateException.class)
    ProblemDetail handleInvalidRunState(InvalidRunStateException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setType(URI.create("urn:sutra:problem:invalid-run-state"));
        problem.setTitle("Invalid workflow run state for operation");
        problem.setProperty("runId", ex.getRunId().toString());
        problem.setProperty("currentStatus", ex.getCurrentStatus().name());
        return problem;
    }

    @ExceptionHandler(WorkflowNotActiveException.class)
    ProblemDetail handleWorkflowNotActive(WorkflowNotActiveException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setType(URI.create("urn:sutra:problem:workflow-not-active"));
        problem.setTitle("Workflow is not active");
        problem.setProperty("workflowId", ex.getWorkflowId().toString());
        problem.setProperty("workflowStatus", ex.getStatus().name());
        return problem;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail handleIllegalArgument(IllegalArgumentException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
        problem.setType(URI.create("urn:sutra:problem:invalid-request"));
        problem.setTitle("Invalid request parameter");
        problem.setProperty("violations", List.of(ex.getMessage()));
        return problem;
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        List<String> violations = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .toList();

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                "Request validation failed"
        );
        problem.setType(URI.create("urn:sutra:problem:validation-failed"));
        problem.setTitle("Request validation failed");
        problem.setProperty("violations", violations);
        return handleExceptionInternal(ex, problem, headers, HttpStatus.BAD_REQUEST, request);
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail handleUnexpectedException(Exception ex) {
        log.error("Unhandled control-plane exception", ex);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "An unexpected internal error occurred"
        );
        problem.setType(URI.create("urn:sutra:problem:internal-error"));
        problem.setTitle("Internal Server Error");
        return problem;
    }
}
