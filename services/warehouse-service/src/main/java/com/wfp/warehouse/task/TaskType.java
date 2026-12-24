package com.wfp.warehouse.task;

/** The kinds of work; each belongs to one {@link SourceType} (database check {@code ck_task_type_matches_source}). */
public enum TaskType {
    RECEIVING, INSPECTION, PUT_AWAY, PICKING, PACKING, DISPOSAL
}
