package com.hyya.emvideoai.exception;

public class TaskExecutionLostException
        extends RuntimeException {

    public TaskExecutionLostException(String message) {
        super(message);
    }
}