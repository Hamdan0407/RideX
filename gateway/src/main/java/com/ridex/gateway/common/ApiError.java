package com.ridex.gateway.common;

public record ApiError(String code, String message, Object details, String correlationId) { }
