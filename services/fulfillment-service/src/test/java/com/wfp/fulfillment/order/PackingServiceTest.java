package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.wfp.fulfillment.attachment.AttachmentClient;
import com.wfp.fulfillment.common.error.ApiException;
import com.wfp.fulfillment.common.error.FieldViolation;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The business rules of UC-FULFILLMENT-011 that need no database. */
class PackingServiceTest {

    private final AttachmentClient attachments = mock(AttachmentClient.class);
    private final PackingService packing = new PackingService(null, null, attachments, null, null);

    @Test
    void withoutPhotosNothingIsAsked() {
        packing.checkPhotos(UUID.randomUUID(), List.of());

        verifyNoInteractions(attachments);
    }

    /** E2: errors[] points at each unusable photo of the request. */
    @Test
    void unusablePhotosAreNamedByTheirPosition() {
        UUID seller = UUID.randomUUID();
        List<UUID> ids = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        when(attachments.invalidIds(seller, Set.copyOf(ids))).thenReturn(Set.of(ids.get(0), ids.get(2)));

        assertThatThrownBy(() -> packing.checkPhotos(seller, ids)).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.code()).isEqualTo("INVALID_ATTACHMENT");
            assertThat(e.errors()).extracting(FieldViolation::field)
                    .containsExactly("attachmentIds[0]", "attachmentIds[2]");
        });
    }

    /** E4: the entity itself refuses to pack an order that is not picked. */
    @Test
    void anOrderThatIsNotPickedCannotBePacked() {
        var order = new FulfillmentOrder();

        assertThatThrownBy(() -> order.pack(1, 1, 1, 1, UUID.randomUUID(), Instant.now()))
                .isInstanceOf(IllegalStateException.class);
    }
}
