package com.wfp.warehouse.task;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** The Task aggregate (architecture/database/warehouse-service.md, 4.7). */
@Entity
@Table(name = "task")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Task {

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private TaskType type;

    @Column(name = "warehouse_id", nullable = false, updatable = false)
    private UUID warehouseId;

    @Column(name = "seller_id", nullable = false, updatable = false)
    private UUID sellerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_type", nullable = false, updatable = false)
    private SourceType sourceType;

    @Column(name = "source_id", nullable = false, updatable = false)
    private UUID sourceId;

    @Column(name = "source_number", nullable = false, updatable = false)
    private String sourceNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TaskStatus status;

    @Column(name = "assignee_staff_member_id")
    private UUID assigneeStaffMemberId;

    @Column(name = "assigned_at")
    private Instant assignedAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "started_by_staff_member_id")
    private UUID startedByStaffMemberId;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "completed_by_user_id")
    private UUID completedByUserId;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancel_reason")
    private String cancelReason;

    @Column(name = "created_from_event_id", nullable = false, updatable = false)
    private UUID createdFromEventId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Version
    private Long version;

    Task(UUID id, TaskType type, SourceRef source, UUID createdFromEventId, Instant now) {
        this.id = id;
        this.type = type;
        this.warehouseId = source.warehouseId();
        this.sellerId = source.sellerId();
        this.sourceType = source.type();
        this.sourceId = source.id();
        this.sourceNumber = source.number();
        this.status = TaskStatus.UNASSIGNED;
        this.createdFromEventId = createdFromEventId;
        this.createdAt = now;
        touch(now);
    }

    void assignTo(UUID staffMemberId, Instant now) {
        assigneeStaffMemberId = staffMemberId;
        assignedAt = now;
        status = TaskStatus.ASSIGNED;
        touch(now);
    }

    void unassign(Instant now) {
        assigneeStaffMemberId = null;
        assignedAt = null;
        status = TaskStatus.UNASSIGNED;
        touch(now);
    }

    /** The assignee starts the work (UC-WAREHOUSE-026). */
    void start(UUID staffMemberId, UUID byUserId, Instant now) {
        status = TaskStatus.IN_PROGRESS;
        startedAt = now;
        startedByStaffMemberId = staffMemberId;
        touch(now);
        updatedBy = byUserId;
    }

    /** Manual assignment (UC-WAREHOUSE-027): a started task stays started and keeps its {@code started_*}. */
    void assignManually(UUID staffMemberId, UUID byUserId, Instant now) {
        assigneeStaffMemberId = staffMemberId;
        assignedAt = now;
        if (status == TaskStatus.UNASSIGNED) {
            status = TaskStatus.ASSIGNED;
        }
        touch(now);
        updatedBy = byUserId;
    }

    void complete(Instant at, UUID byUserId, Instant now) {
        status = TaskStatus.COMPLETED;
        completedAt = at;
        completedByUserId = byUserId;
        touch(now);
    }

    void cancel(Instant at, String reason, Instant now) {
        status = TaskStatus.CANCELLED;
        cancelledAt = at;
        cancelReason = reason;
        touch(now);
    }

    /** The system is the actor unless the caller sets {@code updatedBy} afterwards. */
    private void touch(Instant now) {
        updatedAt = now;
        updatedBy = null;
    }
}
