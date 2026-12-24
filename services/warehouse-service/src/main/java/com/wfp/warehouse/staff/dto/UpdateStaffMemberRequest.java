package com.wfp.warehouse.staff.dto;

import com.wfp.warehouse.common.validation.NoNul;
import com.wfp.warehouse.staff.StaffRole;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Locale;

/**
 * UC-WAREHOUSE-012, with the field rules of {@link CreateStaffMemberRequest}. {@code username} and {@code email} are
 * converted to lower case before validation.
 */
public record UpdateStaffMemberRequest(
        @NotBlank @Size(max = 100) @NoNul String firstName,
        @NotBlank @Size(max = 100) @NoNul String lastName,
        @NotNull @Pattern(regexp = "[a-z0-9._-]{3,255}",
                message = "must have 3 to 255 letters, digits, dots, underscores or hyphens") String username,
        @NotBlank @Email @Size(max = 254) @NoNul String email,
        @NotNull StaffRole role,
        @NotNull Long version) {

    public UpdateStaffMemberRequest {
        firstName = firstName == null ? null : firstName.strip();
        lastName = lastName == null ? null : lastName.strip();
        username = lower(username);
        email = lower(email);
    }

    private static String lower(String value) {
        return value == null ? null : value.strip().toLowerCase(Locale.ROOT);
    }
}
