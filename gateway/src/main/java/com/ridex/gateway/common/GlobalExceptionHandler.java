package com.ridex.gateway.common;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.slf4j.Logger; import org.slf4j.LoggerFactory;
import java.util.NoSuchElementException;
import org.springframework.dao.EmptyResultDataAccessException;
import com.ridex.gateway.identity.IdentityService;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiError> validation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Request validation failed", ex.getBindingResult().getFieldErrors().stream().map(org.springframework.validation.FieldError::getField).distinct().toList(), request);
    }
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    ResponseEntity<ApiError> unreadable(Exception ex,HttpServletRequest request){return error(HttpStatus.BAD_REQUEST,"VALIDATION_ERROR","Invalid request body",null,request);}
    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<ApiError> constraint(ConstraintViolationException ex, HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Request validation failed", null, request);
    }
    @ExceptionHandler({org.springframework.web.bind.MissingRequestHeaderException.class,
        org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class})
    ResponseEntity<ApiError> invalidHeader(Exception ex,HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST,"VALIDATION_ERROR","Required header or parameter is invalid",null,request);
    }
    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiError> unexpected(Exception ex, HttpServletRequest request) {
        log.error("Unhandled request failure type={}", ex.getClass().getSimpleName());
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "An unexpected error occurred", null, request);
    }
    @ExceptionHandler(IdentityService.ConflictException.class)
    ResponseEntity<ApiError> conflict(Exception ex, HttpServletRequest request) { return error(HttpStatus.CONFLICT, "CONFLICT", ex.getMessage(), null, request); }
    @ExceptionHandler(org.springframework.dao.DuplicateKeyException.class)
    ResponseEntity<ApiError> duplicate(Exception ex,HttpServletRequest request) {return error(HttpStatus.CONFLICT,"CONFLICT","Resource already exists",null,request);}
    @ExceptionHandler(IdentityService.UnauthorizedException.class)
    ResponseEntity<ApiError> unauthorized(Exception ex, HttpServletRequest request) { return error(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", ex.getMessage(), null, request); }
    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    ResponseEntity<ApiError> forbidden(Exception ex,HttpServletRequest request){return error(HttpStatus.FORBIDDEN,"FORBIDDEN","Access denied",null,request);}
    @ExceptionHandler(NoSuchElementException.class)
    ResponseEntity<ApiError> missing(Exception ex, HttpServletRequest request) { return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Resource not found", null, request); }
    @ExceptionHandler(EmptyResultDataAccessException.class)
    ResponseEntity<ApiError> missingRow(Exception ex, HttpServletRequest request) { return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Resource not found", null, request); }
    @ExceptionHandler(IllegalStateException.class)
    ResponseEntity<ApiError> state(Exception ex, HttpServletRequest request) { return error(HttpStatus.CONFLICT, "CONFLICT", ex.getMessage(), null, request); }
    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ApiError> badInput(Exception ex, HttpServletRequest request) { return error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", ex.getMessage(), null, request); }
    @ExceptionHandler(com.ridex.gateway.ride.PricingService.PricingUnavailable.class)
    ResponseEntity<ApiError> pricingUnavailable(Exception ex,HttpServletRequest request){return error(HttpStatus.SERVICE_UNAVAILABLE,"PRICING_UNAVAILABLE","No active pricing configuration for vehicle category",null,request);}
    @ExceptionHandler(com.ridex.gateway.ride.RideRateLimiter.Exceeded.class)
    ResponseEntity<ApiError> rideRateLimit(Exception ex,HttpServletRequest request){return error(HttpStatus.TOO_MANY_REQUESTS,"RATE_LIMITED","Rate limit exceeded",null,request);}
    @ExceptionHandler(com.ridex.gateway.engagement.EngagementRateLimiter.Exceeded.class)
    ResponseEntity<ApiError> engagementRateLimit(Exception ex,HttpServletRequest request){return error(HttpStatus.TOO_MANY_REQUESTS,"RATE_LIMITED","Rate limit exceeded",null,request);}
    @ExceptionHandler(com.ridex.gateway.driver.OnboardingCommandIdempotency.RateLimitExceeded.class)
    ResponseEntity<ApiError> rateLimit(Exception ex,HttpServletRequest request) { return error(HttpStatus.TOO_MANY_REQUESTS,"RATE_LIMITED","Rate limit exceeded",null,request); }
    private ResponseEntity<ApiError> error(HttpStatus status, String code, String message, Object details, HttpServletRequest request) {
        return ResponseEntity.status(status).body(new ApiError(code, message, details, MDC.get("correlationId")));
    }
}
