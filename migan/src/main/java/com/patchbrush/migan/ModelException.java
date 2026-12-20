package com.patchbrush.migan;

public final class ModelException extends Exception {
    ModelException(Throwable cause) {
        super(cause.getMessage(), cause);
    }
}
