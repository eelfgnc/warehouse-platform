package com.wfp.attachment.storage;

/** The store answers, but holds no object under the key. */
public class ObjectMissingException extends RuntimeException {

    ObjectMissingException(Throwable cause) {
        super("No object under the key", cause);
    }
}
