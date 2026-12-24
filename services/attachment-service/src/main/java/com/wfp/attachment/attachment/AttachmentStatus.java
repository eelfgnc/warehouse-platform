package com.wfp.attachment.attachment;

/** Lifecycle of an attachment (data model section 4). Only {@code UPLOADED} and {@code LINKED} are visible. */
public enum AttachmentStatus {
    UPLOADING, UPLOADED, LINKED, DELETED
}
