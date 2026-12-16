package com.wfp.gateway.web;

import java.io.IOException;

/** Thrown while the request body is read when it grows beyond the gateway's size limit. */
public class BodyTooLargeException extends IOException {

    public BodyTooLargeException(long maxBytes) {
        super("The request body exceeds the maximum size of " + maxBytes + " bytes.");
    }
}
