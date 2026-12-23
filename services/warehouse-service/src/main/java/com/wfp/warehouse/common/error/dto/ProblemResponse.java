package com.wfp.warehouse.common.error.dto;

import com.wfp.warehouse.common.error.FieldViolation;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** Documents the RFC 9457 problem body of api-conventions section 5 in OpenAPI; the runtime body is a Spring ProblemDetail. */
public record ProblemResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "urn:wfp:problem:duplicate-warehouse-code") String type,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int status,
        String detail,
        String instance,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "DUPLICATE_WAREHOUSE_CODE") String code,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String correlationId,
        List<FieldViolation> errors) {
}
