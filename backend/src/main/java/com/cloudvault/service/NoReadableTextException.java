package com.cloudvault.service;

public class NoReadableTextException extends RuntimeException {
    public NoReadableTextException(String message) {
        super(message);
    }
}
