package com.ridex.gateway.engagement;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CommissionConfiguration {
    private final JdbcTemplate db;
    public CommissionConfiguration(JdbcTemplate db){this.db=db;}
    public record Rule(String category,int basisPoints,long version){}
    @Transactional
    public Rule configure(UUID actor,String role,String category,int basisPoints,long expectedVersion,String reason,String correlation){
        if(!"ADMIN".equals(role))throw new AccessDeniedException("commission role denied");
        if(!java.util.Set.of("BIKE","MINI","SEDAN").contains(category)||basisPoints<0||basisPoints>10000
            ||reason==null||reason.isBlank()||reason.length()>500||expectedVersion<0)throw new IllegalArgumentException("invalid commission configuration");
        var rows=db.queryForList("select basis_points,version from finance_commission_rules where category=? for update",category);
        Integer previous=null;long version=0;
        if(!rows.isEmpty()){
            previous=((Number)rows.get(0).get("basis_points")).intValue();
            version=((Number)rows.get(0).get("version")).longValue();
        }
        if(version!=expectedVersion)throw new IllegalStateException("commission version conflict");
        if(previous!=null&&previous==basisPoints)return new Rule(category,basisPoints,version);
        long next=version+1;OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        if(previous==null)db.update("insert into finance_commission_rules(category,basis_points,version,updated_at) values(?,?,?,?)",category,basisPoints,next,now);
        else db.update("update finance_commission_rules set basis_points=?,version=?,updated_at=? where category=?",basisPoints,next,now,category);
        db.update("insert into finance_commission_rule_audit(id,category,previous_basis_points,next_basis_points,actor_id,reason,correlation_id,version,created_at) values(?,?,?,?,?,?,?,?,?)",
            UUID.randomUUID(),category,previous,basisPoints,actor,reason,correlation,next,now);
        return new Rule(category,basisPoints,next);
    }
}
