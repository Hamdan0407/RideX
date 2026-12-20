package com.ridex.gateway.driver;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.lang.annotation.Annotation;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.RequestBody;

/** Atomically records a command response with its domain mutation and outbox rows. */
@Aspect
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class OnboardingCommandIdempotency {
    private final JdbcTemplate db;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final HttpServletRequest request;

    public OnboardingCommandIdempotency(JdbcTemplate db,TransactionTemplate transactions,ObjectMapper json,HttpServletRequest request) {
        this.db=db;this.transactions=transactions;this.json=json;this.request=request;
    }

    @Around("execution(public * com.ridex.gateway.driver.DriverController.*(..)) || execution(public * com.ridex.gateway.driver.AdminOnboardingController.*(..))")
    public Object execute(ProceedingJoinPoint call) throws Throwable {
        if(org.springframework.web.context.request.RequestContextHolder.getRequestAttributes()==null)return call.proceed();
        String method=request.getMethod();
        UUID subject=UUID.fromString(SecurityContextHolder.getContext().getAuthentication().getName());
        checkRate(subject,method,request.getRequestURI());
        if(!method.equals("POST")&&!method.equals("PUT")&&!method.equals("DELETE"))return call.proceed();
        String key=request.getHeader("Idempotency-Key");
        if(key==null||!key.matches("[A-Za-z0-9_-]{8,100}"))throw new IllegalArgumentException("valid Idempotency-Key required");
        MethodSignature signature=(MethodSignature)call.getSignature();
        String hash=fingerprint(method,request.getRequestURI(),signature,call.getArgs());
        try(org.slf4j.MDC.MDCCloseable ignored=org.slf4j.MDC.putCloseable("causationId",key)) {
            return transactions.execute(status -> {
                String product=db.execute((java.sql.Connection connection)->connection.getMetaData().getDatabaseProductName());
                int inserted;
                if("PostgreSQL".equals(product))inserted=db.update("insert into onboarding_command_idempotency(subject_id,idempotency_key,request_hash,created_at) values(?,?,?,?) on conflict (subject_id,idempotency_key) do nothing",subject,key,hash,OffsetDateTime.now());
                else {
                    try {inserted=db.update("insert into onboarding_command_idempotency(subject_id,idempotency_key,request_hash,created_at) values(?,?,?,?)",subject,key,hash,OffsetDateTime.now());}
                    catch(DuplicateKeyException duplicate){inserted=0;}
                }
                if(inserted==0) {
                    Map<String,Object> row=db.queryForMap("select request_hash,response_json from onboarding_command_idempotency where subject_id=? and idempotency_key=?",subject,key);
                    if(!hash.equals(row.get("request_hash")))throw new IllegalStateException("idempotency key reused for a different command");
                    if(signature.getReturnType().equals(Void.TYPE))return null;
                    try{return json.readValue((String)row.get("response_json"),json.constructType(signature.getMethod().getGenericReturnType()));}
                    catch(Exception error){throw new IllegalStateException("stored idempotent response cannot be read",error);}
                }
                Object result;
                try {result=call.proceed();}
                catch(Throwable error){status.setRollbackOnly();throw new CommandFailure(error);}
                try {
                    db.update("update onboarding_command_idempotency set response_json=? where subject_id=? and idempotency_key=?",
                        signature.getReturnType().equals(Void.TYPE)?null:json.writeValueAsString(result),subject,key);
                } catch(Exception error){status.setRollbackOnly();throw new CommandFailure(error);}
                return result;
            });
        } catch(CommandFailure failure){throw failure.getCause();}
    }

    private void checkRate(UUID subject,String method,String path) {
        String operation=method+" "+path.replaceAll("[0-9a-fA-F]{8}-[0-9a-fA-F-]{27,}","{id}");
        OffsetDateTime window=OffsetDateTime.now(java.time.ZoneOffset.UTC).withSecond(0).withNano(0);
        String product=db.execute((java.sql.Connection connection)->connection.getMetaData().getDatabaseProductName());
        int count;
        if("PostgreSQL".equals(product))count=db.queryForObject(
            "insert into onboarding_api_rate_limits(subject_id,operation,window_start,request_count) values(?,?,?,1) on conflict (subject_id,operation,window_start) do update set request_count=onboarding_api_rate_limits.request_count+1 returning request_count",
            Integer.class,subject,operation,window);
        else {
            int updated=db.update("update onboarding_api_rate_limits set request_count=request_count+1 where subject_id=? and operation=? and window_start=?",subject,operation,window);
            if(updated==0) {
                try{db.update("insert into onboarding_api_rate_limits(subject_id,operation,window_start,request_count) values(?,?,?,1)",subject,operation,window);}
                catch(DuplicateKeyException duplicate){db.update("update onboarding_api_rate_limits set request_count=request_count+1 where subject_id=? and operation=? and window_start=?",subject,operation,window);}
            }
            count=db.queryForObject("select request_count from onboarding_api_rate_limits where subject_id=? and operation=? and window_start=?",Integer.class,subject,operation,window);
        }
        if(count>(method.equals("GET")?60:30))throw new RateLimitExceeded();
    }
    public static final class RateLimitExceeded extends RuntimeException {}

    private String fingerprint(String method,String path,MethodSignature signature,Object[] args) {
        try {
            Object body=null;
            Annotation[][] annotations=signature.getMethod().getParameterAnnotations();
            for(int i=0;i<annotations.length;i++)for(Annotation annotation:annotations[i])
                if(annotation.annotationType().equals(RequestBody.class))body=args[i];
            byte[] input=(method+"\n"+path+"\n"+json.writeValueAsString(body)).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input));
        } catch(Exception error){throw new IllegalStateException("command fingerprint failed",error);}
    }
    private static final class CommandFailure extends RuntimeException {
        CommandFailure(Throwable cause){super(cause);}
    }
}
