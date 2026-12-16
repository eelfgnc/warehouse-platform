package com.wfp.gateway.web;

import com.wfp.gateway.error.EdgeException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Enforces the request body limit (ADR-0009) with {@code 413 FILE_TOO_LARGE}: a declared {@code Content-Length}
 * above the limit is rejected before the body is read; bodies without a length (chunked) are counted while they
 * are streamed and fail with {@link BodyTooLargeException} once the limit is passed. The default is slightly above
 * 10 MiB so a file of exactly 10 MiB with its multipart overhead passes (UC-ATTACHMENT-001 E1); the attachment
 * service answers for anything just above 10 MiB.
 */
public class RequestSizeLimitFilter extends OncePerRequestFilter {

    private final long maxBytes;
    private final HandlerExceptionResolver resolver;

    public RequestSizeLimitFilter(long maxBytes, HandlerExceptionResolver resolver) {
        this.maxBytes = maxBytes;
        this.resolver = resolver;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (request.getContentLengthLong() > maxBytes) {
            resolver.resolveException(request, response, null, new EdgeException(HttpStatus.CONTENT_TOO_LARGE,
                    "FILE_TOO_LARGE", "The request body exceeds the maximum size of " + maxBytes + " bytes."));
            return;
        }
        chain.doFilter(new Limited(request, maxBytes), response);
    }

    private static final class Limited extends HttpServletRequestWrapper {

        private final long maxBytes;
        private ServletInputStream stream;

        Limited(HttpServletRequest request, long maxBytes) {
            super(request);
            this.maxBytes = maxBytes;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (stream == null) {
                stream = new Counting(super.getInputStream(), maxBytes);
            }
            return stream;
        }
    }

    private static final class Counting extends ServletInputStream {

        private final ServletInputStream delegate;
        private final long maxBytes;
        private long count;

        Counting(ServletInputStream delegate, long maxBytes) {
            this.delegate = delegate;
            this.maxBytes = maxBytes;
        }

        private int counted(int n) throws IOException {
            if (n > 0) {
                count += n;
                if (count > maxBytes) {
                    throw new BodyTooLargeException(maxBytes);
                }
            }
            return n;
        }

        @Override
        public int read() throws IOException {
            int b = delegate.read();
            if (b >= 0) {
                counted(1);
            }
            return b;
        }

        @Override
        public int read(byte[] buffer, int off, int len) throws IOException {
            return counted(delegate.read(buffer, off, len));
        }

        @Override
        public boolean isFinished() {
            return delegate.isFinished();
        }

        @Override
        public boolean isReady() {
            return delegate.isReady();
        }

        @Override
        public void setReadListener(ReadListener listener) {
            delegate.setReadListener(listener);
        }
    }
}
