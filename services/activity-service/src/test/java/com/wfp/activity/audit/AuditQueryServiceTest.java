package com.wfp.activity.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.wfp.activity.common.error.ApiException;
import com.wfp.activity.common.security.CurrentUser;
import com.wfp.activity.common.security.Roles;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/** UC-ACTIVITY-003: what the service decides before it reads. */
class AuditQueryServiceTest {

    private final AuditEntryQueryRepository repository = mock(AuditEntryQueryRepository.class);
    private final AuditQueryService service = new AuditQueryService(repository);
    private final PageRequest page = PageRequest.of(0, 20, Sort.by("occurredAt").descending());

    private static CurrentUser manager(UUID... warehouses) {
        return new CurrentUser(UUID.randomUUID(), null, Set.of(Roles.WAREHOUSE_MANAGER), Set.of(warehouses));
    }

    private static AuditEntryQueryRepository.Filter warehouse(UUID id) {
        return new AuditEntryQueryRepository.Filter(null, null, id, null, null, null, null, null);
    }

    /** A1 and A2: nothing is read at all. */
    @Test
    void emptyScopeAndForeignWarehouseDoNotRead() {
        assertThat(service.list(manager(), warehouse(null), page)).isEmpty();
        assertThat(service.list(manager(UUID.randomUUID()), warehouse(UUID.randomUUID()), page)).isEmpty();
        verifyNoInteractions(repository);
    }

    /** E1. */
    @Test
    void entryThatTheScopeHidesIsNotFound() {
        var user = manager(UUID.randomUUID());
        UUID id = UUID.randomUUID();
        when(repository.findById(id, user.warehouseScope())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(user, id)).isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("RESOURCE_NOT_FOUND");
    }
}
