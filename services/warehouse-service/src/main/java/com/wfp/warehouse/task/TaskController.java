package com.wfp.warehouse.task;

import com.wfp.warehouse.common.error.dto.ProblemResponse;
import com.wfp.warehouse.common.idempotency.IdempotencyService;
import com.wfp.warehouse.common.idempotency.RequestHasher;
import com.wfp.warehouse.common.security.CurrentUser;
import com.wfp.warehouse.common.security.CurrentUserProvider;
import com.wfp.warehouse.common.web.SortParameter;
import com.wfp.warehouse.task.dto.AssignTaskRequest;
import com.wfp.warehouse.task.dto.StartTaskRequest;
import com.wfp.warehouse.task.dto.TaskResponse;
import com.wfp.warehouse.task.dto.TaskSummaryResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PagedModel;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/v1/tasks")
@Tag(name = "tasks")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class TaskController {

    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    private static final int MAX_PAGE = 21_474_836;
    private static final String PROBLEM = "application/problem+json";
    private static final String STAFF = "hasAnyRole('WAREHOUSE_WORKER','WAREHOUSE_MANAGER','ADMIN')";
    private static final String MANAGER = "hasAnyRole('WAREHOUSE_MANAGER','ADMIN')";
    // admins are not staff members and cannot be assignees (UC-WAREHOUSE-026 E6)
    private static final String ASSIGNEE = "hasAnyRole('WAREHOUSE_WORKER','WAREHOUSE_MANAGER') and !hasRole('ADMIN')";

    private final TaskQueryService queries;
    private final TaskActionService actions;
    private final CurrentUserProvider currentUser;
    private final IdempotencyService idempotency;
    private final RequestHasher hasher;
    private final JsonMapper json;

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(STAFF)
    @Operation(operationId = "listTasks", summary = "List tasks",
            description = "Workers see the tasks assigned to them, managers those of their warehouses, admins all.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "createdAt, assignedAt or type with asc or desc; repeatable. Default createdAt,desc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "A page of tasks", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<TaskSummaryResponse> list(
            @RequestParam(required = false) List<TaskStatus> status,
            @RequestParam(required = false) List<TaskType> type,
            @RequestParam(required = false) UUID warehouseId,
            @RequestParam(required = false) UUID assigneeId,
            @RequestParam(required = false) SourceType sourceType,
            @RequestParam(required = false) UUID sourceId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size, HttpServletRequest http) {
        var sort = SortParameter.parse(http.getParameterValues("sort"), Sort.by("createdAt").descending(),
                Set.of("createdAt", "assignedAt", "type"));
        var filters = new TaskQueryService.Filters(present(status), present(type), warehouseId, assigneeId,
                sourceType, sourceId);
        return new PagedModel<>(queries.list(currentUser.require(), filters, page, size, sort));
    }

    /** An empty value ("status=") is no filter. */
    private static <T> List<T> present(List<T> values) {
        return values == null ? null : values.stream().filter(Objects::nonNull).toList();
    }

    @GetMapping(value = "/{taskId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(STAFF)
    @Operation(operationId = "getTask", summary = "Get a task with its source context and assignment history")
    @ApiResponse(responseCode = "200", description = "The task",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = TaskResponse.class)))
    @ApiResponse(responseCode = "400", description = "taskId is not a UUID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Not found, or not visible to the caller (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    TaskResponse get(@PathVariable UUID taskId) {
        return queries.get(currentUser.require(), taskId);
    }

    @PostMapping(value = "/{taskId}/start", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ASSIGNEE)
    @Operation(operationId = "startTask", summary = "Start an assigned task (its assignee)")
    @ApiResponse(responseCode = "200", description = "The task",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = TaskResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid taskId or Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a worker or manager, or an inactive one (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Not found, or not visible to the caller (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "TASK_ALREADY_STARTED, INVALID_STATE_TRANSITION, CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "TASK_NOT_ASSIGNED_TO_CALLER, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> start(@PathVariable UUID taskId,
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @RequestBody(required = false) StartTaskRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        Long version = request == null ? null : request.version();
        // the task ID is part of the request URI and so of the hash
        String hash = hasher.hash("startTask", http.getRequestURI(), String.valueOf(version));
        return idempotency.execute(user.userId(), idempotencyKey, "startTask", hash,
                () -> ResponseEntity.ok(actions.start(user, taskId, version)));
    }

    @PostMapping(value = "/{taskId}/assign", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(MANAGER)
    @Operation(operationId = "assignTask", summary = "Assign or reassign a task (manager, admin)",
            description = "A started task stays started. Assigning to the current assignee changes nothing.")
    @ApiResponse(responseCode = "200", description = "The task",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = TaskResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid taskId or Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a manager or admin, or an inactive manager (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Not found, or in a warehouse of which the caller is not a member (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION, INVALID_STATE_TRANSITION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, WAREHOUSE_INACTIVE, ASSIGNEE_INACTIVE, ASSIGNEE_NOT_IN_WAREHOUSE, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> assign(@PathVariable UUID taskId,
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody AssignTaskRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        String hash = hasher.hash("assignTask", http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.execute(user.userId(), idempotencyKey, "assignTask", hash, () -> ResponseEntity.ok(
                actions.assign(user, taskId, request.assigneeStaffMemberId(), request.version())));
    }
}
