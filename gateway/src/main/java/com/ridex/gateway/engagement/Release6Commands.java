package com.ridex.gateway.engagement;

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
public class Release6Commands {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    public Release6Commands(JdbcTemplate db,TransactionTemplate tx,ObjectMapper json){this.db=db;this.tx=tx;this.json=json;}
    public <T>T execute(UUID actor,String key,String action,Object request,Class<T> type,Supplier<T> work){
        if(key==null||!key.matches("[A-Za-z0-9_-]{8,100}"))throw new IllegalArgumentException("valid Idempotency-Key required");
        String hash=hash(action,request);
        return tx.execute(status->{
            String product=db.execute((java.sql.Connection c)->c.getMetaData().getDatabaseProductName());
            int inserted;
            if("PostgreSQL".equals(product))inserted=db.update("insert into release6_command_idempotency(actor_id,idempotency_key,command_hash,created_at) values(?,?,?,?) on conflict (actor_id,idempotency_key) do nothing",actor,key,hash,OffsetDateTime.now(ZoneOffset.UTC));
            else{try{inserted=db.update("insert into release6_command_idempotency(actor_id,idempotency_key,command_hash,created_at) values(?,?,?,?)",actor,key,hash,OffsetDateTime.now(ZoneOffset.UTC));}catch(DuplicateKeyException duplicate){inserted=0;}}
            if(inserted==0){
                Map<String,Object> row=db.queryForMap("select command_hash,response_json from release6_command_idempotency where actor_id=? and idempotency_key=?",actor,key);
                if(!hash.equals(row.get("command_hash")))throw new IllegalStateException("idempotency key reused for different command");
                try{return json.readValue((String)row.get("response_json"),type);}catch(Exception error){throw new IllegalStateException("stored response unavailable",error);}
            }
            T result=work.get();
            try{db.update("update release6_command_idempotency set response_json=? where actor_id=? and idempotency_key=?",json.writeValueAsString(result),actor,key);}catch(Exception error){throw new IllegalStateException("response storage failed",error);}
            return result;
        });
    }
    private String hash(String action,Object request){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((action+"\n"+json.writeValueAsString(request)).getBytes(StandardCharsets.UTF_8)));}
        catch(Exception error){throw new IllegalStateException("command fingerprint failed",error);}
    }
}
