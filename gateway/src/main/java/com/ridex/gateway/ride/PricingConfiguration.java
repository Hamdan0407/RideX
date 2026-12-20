package com.ridex.gateway.ride;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Configuration operations run only through an audited, authenticated administrative process. */
@Service
public class PricingConfiguration {
    private static final long MAX_RULE_AMOUNT_PAISE=1_000_000_000L;
    private final JdbcTemplate db;
    public PricingConfiguration(JdbcTemplate db){this.db=db;}
    public record Rule(String category,String version,long basePaise,long distancePaisePerKm,long timePaisePerMinute,
                       long bookingPaise,int taxBasisPoints,int surgeBasisPoints,long waitingPaise,long discountPaise){}
    @Transactional
    public UUID createAndActivate(Rule rule,UUID actor,String reason,String correlation){
        if(actor==null||reason==null||reason.isBlank()||correlation==null||correlation.isBlank())throw new IllegalArgumentException("audited pricing change requires actor, reason and correlation");
        if(!Set.of("BIKE","MINI","SEDAN").contains(rule.category())||rule.version()==null||rule.version().isBlank()
            ||rule.basePaise()<0||rule.distancePaisePerKm()<0||rule.timePaisePerMinute()<0||rule.bookingPaise()<0
            ||rule.taxBasisPoints()<0||rule.taxBasisPoints()>10000||rule.surgeBasisPoints()<10000||rule.surgeBasisPoints()>30000
            ||rule.waitingPaise()<0||rule.discountPaise()<0
            ||rule.basePaise()>MAX_RULE_AMOUNT_PAISE||rule.distancePaisePerKm()>MAX_RULE_AMOUNT_PAISE
            ||rule.timePaisePerMinute()>MAX_RULE_AMOUNT_PAISE||rule.bookingPaise()>MAX_RULE_AMOUNT_PAISE
            ||rule.waitingPaise()>MAX_RULE_AMOUNT_PAISE||rule.discountPaise()>MAX_RULE_AMOUNT_PAISE)
            throw new IllegalArgumentException("invalid pricing rule");
        UUID id=UUID.randomUUID();OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        db.update("insert into pricing_rules(id,category,pricing_version,base_paise,distance_paise_per_km,time_paise_per_minute,booking_paise,tax_basis_points,surge_basis_points,waiting_paise,discount_paise,created_at,created_by) values(?,?,?,?,?,?,?,?,?,?,?,?,?)",
            id,rule.category(),rule.version(),rule.basePaise(),rule.distancePaisePerKm(),rule.timePaisePerMinute(),rule.bookingPaise(),rule.taxBasisPoints(),rule.surgeBasisPoints(),rule.waitingPaise(),rule.discountPaise(),now,actor);
        var previous=db.queryForList("select rule_id from active_pricing_rules where category=? for update",rule.category());
        UUID old=previous.isEmpty()?null:(UUID)previous.get(0).get("rule_id");
        if(previous.isEmpty())db.update("insert into active_pricing_rules(category,rule_id) values(?,?)",rule.category(),id);
        else db.update("update active_pricing_rules set rule_id=? where category=?",id,rule.category());
        db.update("insert into pricing_rule_activations(id,category,previous_rule_id,activated_rule_id,actor_id,reason,correlation_id,activated_at) values(?,?,?,?,?,?,?,?)",
            UUID.randomUUID(),rule.category(),old,id,actor,reason,correlation,now);
        return id;
    }
}
