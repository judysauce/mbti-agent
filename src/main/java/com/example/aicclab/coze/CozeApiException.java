package com.example.aicclab.coze;

public class CozeApiException extends RuntimeException {
    private final int httpStatus;
    private final String responseBody;

    public CozeApiException(int httpStatus, String responseBody, String message) {
        super(message);
        this.httpStatus = httpStatus;
        this.responseBody = responseBody;
    }

    public CozeApiException(int httpStatus, String responseBody, String message, Throwable cause) {
        super(message, cause);
        this.httpStatus = httpStatus;
        this.responseBody = responseBody;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public String getResponseBody() {
        return responseBody;
    }
}

