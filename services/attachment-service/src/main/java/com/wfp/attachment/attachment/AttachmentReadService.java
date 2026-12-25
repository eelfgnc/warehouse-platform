package com.wfp.attachment.attachment;

import com.wfp.attachment.attachment.dto.AttachmentResponse;
import com.wfp.attachment.common.error.ApiException;
import com.wfp.attachment.common.security.CurrentUser;
import com.wfp.attachment.common.security.CurrentUserProvider;
import com.wfp.attachment.common.web.CorrelationIdFilter;
import com.wfp.attachment.storage.ObjectMissingException;
import com.wfp.attachment.storage.ObjectStore;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;

/**
 * UC-ATTACHMENT-002. No database transaction spans the download, so a slow client holds no database connection.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AttachmentReadService {

    private static final int BUFFER = 16 * 1024;

    private final CurrentUserProvider currentUser;
    private final AttachmentRepository attachments;
    private final ObjectStore objects;

    public AttachmentResponse metadata(UUID id) {
        CurrentUser user = currentUser.require();
        Attachment attachment = readable(user, id);
        AttachmentRepository.FirstReference reference = attachment.getStatus() == AttachmentStatus.LINKED
                ? attachments.findFirstReference(id).orElse(null) : null;
        return AttachmentMapper.toResponse(attachment, user, reference);
    }

    /**
     * Streams the file into the response. The status and headers are only set once storage has delivered the first
     * bytes, so an unreadable object is still a clean {@code 503}. A failure after the response is committed cannot
     * be reported any more: the response stays shorter than its {@code Content-Length}, which the client sees as a
     * broken download.
     */
    public void download(UUID id, HttpServletResponse response) {
        CurrentUser user = currentUser.require();
        Attachment attachment = readable(user, id);
        ResponseInputStream<GetObjectResponse> object = open(user, attachment);
        boolean completed = false;
        try {
            Long stored = object.response().contentLength();
            if (stored != null && stored != attachment.getSizeBytes()) {
                log.error("The object of attachment {} has {} bytes, expected {}", id, stored,
                        attachment.getSizeBytes());
                throw unavailable();
            }
            completed = copy(attachment, object, response);
        } finally {
            if (!completed) {
                object.abort(); // drop the storage connection instead of reading the rest of the file
            }
            close(id, object);
        }
    }

    private Attachment readable(CurrentUser user, UUID id) {
        return attachments.findById(id)
                .filter(attachment -> AttachmentAccess.canRead(user, attachment))
                .orElseThrow(AttachmentAccess::notFound);
    }

    private ResponseInputStream<GetObjectResponse> open(CurrentUser user, Attachment attachment) {
        try {
            return objects.open(attachment.getObjectKey());
        } catch (ObjectMissingException e) {
            readable(user, attachment.getId()); // deleted in the meantime: 404
            log.error("The object of attachment {} is missing", attachment.getId());
            throw unavailable();
        } catch (RuntimeException e) {
            log.warn("Reading attachment {} failed: {}", attachment.getId(), e.toString());
            throw unavailable();
        }
    }

    /** @return whether the whole file was written */
    private boolean copy(Attachment attachment, ResponseInputStream<GetObjectResponse> object,
                         HttpServletResponse response) {
        byte[] buffer = new byte[BUFFER];
        OutputStream out = null;
        long written = 0;
        while (true) {
            int read;
            try {
                read = object.read(buffer);
                if (read < 0 && written != attachment.getSizeBytes()) {
                    throw new IOException("The object has " + written + " bytes, expected "
                            + attachment.getSizeBytes());
                }
            } catch (IOException | RuntimeException e) {
                log.warn("Reading attachment {} failed: {}", attachment.getId(), e.toString());
                if (response.isCommitted()) {
                    return false;
                }
                String correlationId = response.getHeader(CorrelationIdFilter.HEADER);
                response.reset();
                response.setHeader(CorrelationIdFilter.HEADER, correlationId);
                throw unavailable();
            }
            if (read < 0) {
                return true;
            }
            try {
                if (out == null) {
                    headers(attachment, response);
                    out = response.getOutputStream();
                }
                out.write(buffer, 0, read);
                written += read;
            } catch (IOException e) {
                log.debug("The client of attachment {} went away: {}", attachment.getId(), e.toString());
                return false;
            }
        }
    }

    /**
     * The stored, server-detected type and {@code nosniff}, so the browser never treats a file as something else.
     * Images opened directly are also sandboxed. PDFs are not: browsers refuse to show a sandboxed PDF.
     */
    private static void headers(Attachment attachment, HttpServletResponse response) {
        response.setStatus(HttpStatus.OK.value());
        response.setContentType(attachment.getContentType());
        response.setContentLengthLong(attachment.getSizeBytes());
        ContentDisposition.Builder disposition = ContentDisposition.inline();
        boolean ascii = StandardCharsets.US_ASCII.newEncoder().canEncode(attachment.getFileName());
        disposition.filename(attachment.getFileName(), ascii ? StandardCharsets.US_ASCII : StandardCharsets.UTF_8);
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, disposition.build().toString());
        response.setHeader("X-Content-Type-Options", "nosniff");
        if (attachment.getContentType().startsWith("image/")) {
            response.setHeader("Content-Security-Policy", "default-src 'none'; sandbox");
        }
    }

    private static void close(UUID id, ResponseInputStream<GetObjectResponse> object) {
        try {
            object.close();
        } catch (IOException e) {
            log.debug("Closing the object of attachment {} failed: {}", id, e.toString());
        }
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE",
                "The file cannot be read at the moment. Try again later.");
    }
}
