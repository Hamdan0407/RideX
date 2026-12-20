package com.ridex.gateway.ride;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class RideCommandExecutor {
    private final JdbcTemplate db;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    public RideCommandExecutor(JdbcTemplate db,TransactionTemplate transactions,ObjectMapper json){
        this.db=db;this.transactions=transactions;this.json=json;
    }
    public <T> T execute(UUID subject,String key,String method,String path,Object request,Class<T> type,Supplier<T> command){
        if(key==null||!key.matches("[A-Za-z0-9_-]{8,100}"))throw new IllegalArgumentException("valid Idempotency-Key required");
        String hash=hash(method,path,request);
        return transactions.execute(status->{
            String product=db.execute((java.sql.Connection connection)->connection.getMetaData().getDatabaseProductName());
            int inserted;
            if("PostgreSQL".equals(product))inserted=db.update("insert into ride_command_idempotency(passenger_id,idempotency_key,command_hash,created_at) values(?,?,?,?) on conflict (passenger_id,idempotency_key) do nothing",subject,key,hash,OffsetDateTime.now(ZoneOffset.UTC));
            else {
                try{inserted=db.update("insert into ride_command_idempotency(passenger_id,idempotency_key,command_hash,created_at) values(?,?,?,?)",subject,key,hash,OffsetDateTime.now(ZoneOffset.UTC));}
                catch(DuplicateKeyException duplicate){inserted=0;}
            }
            if(inserted==0){
                Map<String,Object> row=db.queryForMap("select command_hash,response_json from ride_command_idempotency where passenger_id=? and idempotency_key=?",subject,key);
                if(!hash.equals(row.get("command_hash")))throw new IllegalStateException("idempotency key reused for a different command");
                try{return json.readValue((String)row.get("response_json"),type);}
                catch(Exception error){throw new IllegalStateException("stored ride response cannot be read",error);}
            }
            T result=command.get();
            try{db.update("update ride_command_idempotency set response_json=? where passenger_id=? and idempotency_key=?",json.writeValueAsString(result),subject,key);}
            catch(Exception error){throw new IllegalStateException("ride response cannot be stored",error);}
            return result;
        });
    }
    private String hash(String method,String path,Object request){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(
            (method+"\n"+path+"\n"+json.writeValueAsString(request)).getBytes(StandardCharsets.UTF_8)));}
        catch(Exception error){throw new IllegalStateException("ride command fingerprint failed",error);}
    }
}
