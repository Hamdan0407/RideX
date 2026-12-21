package com.ridex.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ridex.gateway.engagement.PaymentService;
import com.ridex.gateway.engagement.CommissionConfiguration;
import com.ridex.gateway.engagement.RatingService;
import com.ridex.gateway.ride.PricingConfiguration;
import com.ridex.gateway.ride.RideModels.Location;
import com.ridex.gateway.ride.RideModels.RideRequest;
import com.ridex.gateway.ride.RideService;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class Release6FinanceRatingTests {
    @Autowired JdbcTemplate db;
    @Autowired PricingConfiguration prices;
    @Autowired RideService rides;
    @Autowired PaymentService payments;
    @Autowired CommissionConfiguration commissions;
    @Autowired RatingService ratings;

    record Fixture(UUID passenger,UUID driverUser,UUID rideId){}
    Fixture completedRide(){
        UUID passenger=UUID.randomUUID(),driverUser=UUID.randomUUID(),driverId=UUID.randomUUID();
        OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at) values(?,?,?,?,?,?)",driverId,driverUser,"Release 6 Fixture","APPROVED",now,now);
        prices.createAndActivate(new PricingConfiguration.Rule("BIKE",UUID.randomUUID().toString(),10000,1200,300,200,500,10000,0,0),passenger,"release6 fixture","release6-test");
        var ride=rides.create(passenger,new RideRequest("BIKE",new Location(13.0827,80.2707),new Location(13.0674,80.2376)),"release6-test");
        db.update("update rides set status='RIDE_COMPLETED',driver_id=?,final_total_paise=20000 where id=?",driverId,ride.id());
        db.update("merge into finance_commission_rules(category,basis_points,updated_at) key(category) values('BIKE',2000,?)",now);
        return new Fixture(passenger,driverUser,ride.id());
    }
    @Test void cashCollectionCreatesBalancedLedgerAndRefundCannotExceedPayment(){
        Fixture f=completedRide();
        var created=payments.create(f.passenger(),f.rideId(),"CASH","release6-cash");
        db.update("update finance_commission_rules set basis_points=5000 where category='BIKE'");
        assertThat(created.status()).isEqualTo("PENDING");
        assertThat(payments.create(f.passenger(),f.rideId(),"CASH","release6-cash").id()).isEqualTo(created.id());
        assertThatThrownBy(()->payments.create(f.passenger(),f.rideId(),"RAZORPAY","release6-cash")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->payments.cashCollected(UUID.randomUUID(),created.id(),0,"release6-cash")).isInstanceOf(java.util.NoSuchElementException.class);
        var captured=payments.cashCollected(f.driverUser(),created.id(),0,"release6-cash");
        assertThat(captured.status()).isEqualTo("CAPTURED");
        assertThat(payments.cashCollected(f.driverUser(),created.id(),0,"release6-cash").status()).isEqualTo("CAPTURED");
        assertThat(payments.reconcile().imbalance()).isZero();
        assertThat(payments.reconcile().imbalancedTransactions()).isZero();
        assertThat(db.queryForObject("select amount_paise from finance_payouts where payment_id=?",Long.class,created.id())).isEqualTo(16000);
        var refund=payments.refund(UUID.randomUUID(),"ADMIN",created.id(),5000,"cash adjustment","release6-cash");
        assertThatThrownBy(()->payments.refund(UUID.randomUUID(),"PASSENGER",created.id(),1,"fraud","release6-cash")).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThatThrownBy(()->payments.refund(UUID.randomUUID(),"ADMIN",created.id(),16000,"too much","release6-cash")).isInstanceOf(IllegalStateException.class);
        assertThat(payments.settleCashRefund(UUID.randomUUID(),"ADMIN",created.id(),refund.id(),"cash-ref-12345","release6-cash").status()).isEqualTo("COMPLETED");
        assertThat(payments.reconcile().imbalance()).isZero();
        assertThat(db.queryForObject("select count(*) from finance_ledger_entries where payment_id=?",Integer.class,created.id())).isEqualTo(6);
        UUID admin=UUID.randomUUID();
        assertThat(payments.settlePayout(admin,"ADMIN",created.id(),"payout-ref-12345","release6-cash").amountPaise()).isEqualTo(12000);
        assertThat(payments.settlePayout(admin,"ADMIN",created.id(),"payout-ref-12345","release6-cash").status()).isEqualTo("PAID");
        assertThat(payments.reconcile().imbalance()).isZero();
        var later=payments.refund(admin,"ADMIN",created.id(),1000,"later adjustment","release6-cash");
        payments.settleCashRefund(admin,"ADMIN",created.id(),later.id(),"cash-ref-later","release6-cash");
        assertThat(db.queryForObject("select coalesce(sum(amount_paise),0) from finance_ledger_entries where payment_id=? and account='DRIVER_RECEIVABLE'",Long.class,created.id())).isEqualTo(800);
        assertThat(payments.reconcile().imbalance()).isZero();
    }
    @Test void signedRazorpayCaptureIsIdempotentAndTamperingIsDenied()throws Exception{
        Fixture f=completedRide();
        var created=payments.create(f.passenger(),f.rideId(),"RAZORPAY","release6-online");
        db.update("update finance_payments set provider_order_id='order_release6_test' where id=?",created.id());
        db.update("update finance_payment_attempts set provider_order_id='order_release6_test' where id=?",created.id());
        String body="{\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_release6_test\",\"order_id\":\"order_release6_test\",\"amount\":20000,\"currency\":\"INR\"}}}}";
        Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec("test-only-razorpay-webhook-signature-key-0123456789".getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
        String signature=HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        assertThatThrownBy(()->payments.razorpayWebhook(body,"0".repeat(64),"evt-1","release6-online")).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThat(payments.razorpayWebhook(body,signature,"evt-1","release6-online").status()).isEqualTo("CAPTURED");
        assertThat(payments.razorpayWebhook(body,signature,"evt-1","release6-online").status()).isEqualTo("CAPTURED");
        assertThat(payments.razorpayWebhook(body,signature,"evt-2","release6-online").status()).isEqualTo("CAPTURED");
        assertThat(db.queryForObject("select count(*) from finance_ledger_entries where payment_id=?",Integer.class,created.id())).isEqualTo(3);
        assertThat(payments.reconcile().imbalance()).isZero();
        UUID admin=UUID.randomUUID();
        var refund=payments.refund(admin,"ADMIN",created.id(),4000,"online adjustment","release6-online");
        String refundBody="{\"event\":\"refund.processed\",\"payload\":{\"refund\":{\"entity\":{\"id\":\"rfnd_release6_test\",\"payment_id\":\"pay_release6_test\",\"receipt\":\""+refund.id()+"\",\"amount\":4000,\"currency\":\"INR\"}}}}";
        String refundSignature=HexFormat.of().formatHex(mac.doFinal(refundBody.getBytes(StandardCharsets.UTF_8)));
        payments.razorpayWebhook(refundBody,refundSignature,"evt-refund-1","release6-online");
        payments.razorpayWebhook(refundBody,refundSignature,"evt-refund-1","release6-online");
        assertThat(db.queryForObject("select status from finance_refunds where id=?",String.class,refund.id())).isEqualTo("COMPLETED");
        assertThat(payments.reconcile().imbalance()).isZero();
    }
    @Test void failedOnlinePaymentCanRetryWithoutLosingOldAttemptAndLateCaptureRaisesAlert()throws Exception{
        Fixture f=completedRide();
        var created=payments.create(f.passenger(),f.rideId(),"RAZORPAY","release6-retry");
        db.update("update finance_payments set provider_order_id='order_old_test' where id=?",created.id());
        db.update("update finance_payment_attempts set provider_order_id='order_old_test' where id=?",created.id());
        String failed="{\"event\":\"payment.failed\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_old_test\",\"order_id\":\"order_old_test\",\"amount\":20000,\"currency\":\"INR\"}}}}";
        Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec("test-only-razorpay-webhook-signature-key-0123456789".getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
        String failedSignature=HexFormat.of().formatHex(mac.doFinal(failed.getBytes(StandardCharsets.UTF_8)));
        assertThat(payments.razorpayWebhook(failed,failedSignature,"evt-failed-old","release6-retry").status()).isEqualTo("FAILED");
        assertThatThrownBy(()->payments.retry(UUID.randomUUID(),created.id(),1,"release6-retry")).isInstanceOf(java.util.NoSuchElementException.class);
        var retried=payments.retry(f.passenger(),created.id(),1,"release6-retry");
        assertThat(retried.status()).isEqualTo("PENDING");
        assertThat(db.queryForObject("select count(*) from finance_payment_attempts where payment_id=?",Integer.class,created.id())).isEqualTo(2);
        String captured="{\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_old_test\",\"order_id\":\"order_old_test\",\"amount\":20000,\"currency\":\"INR\"}}}}";
        String capturedSignature=HexFormat.of().formatHex(mac.doFinal(captured.getBytes(StandardCharsets.UTF_8)));
        assertThat(payments.razorpayWebhook(captured,capturedSignature,"evt-late-old","release6-retry").status()).isEqualTo("PENDING");
        assertThat(db.queryForObject("select count(*) from finance_reconciliation_alerts where payment_id=?",Integer.class,created.id())).isEqualTo(1);
        assertThat(payments.reconcile().lateCaptureAlerts()).isGreaterThanOrEqualTo(1);
        assertThat(db.queryForObject("select count(*) from finance_ledger_entries where payment_id=?",Integer.class,created.id())).isZero();
    }
    @Test void completedRideHasAtMostOneRatingPerPartyAndOwnershipIsEnforced(){
        Fixture f=completedRide();
        assertThatThrownBy(()->ratings.submit(UUID.randomUUID(),"PASSENGER",f.rideId(),5,null,"release6-rating")).isInstanceOf(java.util.NoSuchElementException.class);
        var passenger=ratings.submit(f.passenger(),"PASSENGER",f.rideId(),5,"safe ride","release6-rating");
        assertThat(ratings.submit(f.passenger(),"PASSENGER",f.rideId(),5,"safe ride","release6-rating").id()).isEqualTo(passenger.id());
        assertThatThrownBy(()->ratings.submit(f.passenger(),"PASSENGER",f.rideId(),1,"changed","release6-rating")).isInstanceOf(IllegalStateException.class);
        ratings.submit(f.driverUser(),"DRIVER",f.rideId(),4,null,"release6-rating");
        assertThat(db.queryForObject("select count(*) from ride_ratings where ride_id=?",Integer.class,f.rideId())).isEqualTo(2);
        assertThatThrownBy(()->ratings.submit(f.driverUser(),"DRIVER",f.rideId(),0,null,"release6-rating")).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void commissionChangesRequireAdminVersionAndAudit(){
        UUID admin=UUID.randomUUID();
        assertThatThrownBy(()->commissions.configure(admin,"PASSENGER","SEDAN",2000,0,"fixture","release6-commission"))
            .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThat(commissions.configure(admin,"ADMIN","SEDAN",2000,0,"fixture","release6-commission").version()).isEqualTo(1);
        assertThatThrownBy(()->commissions.configure(admin,"ADMIN","SEDAN",3000,0,"stale","release6-commission"))
            .isInstanceOf(IllegalStateException.class);
        assertThat(commissions.configure(admin,"ADMIN","SEDAN",3000,1,"adjustment","release6-commission").version()).isEqualTo(2);
        assertThat(db.queryForObject("select count(*) from finance_commission_rule_audit where category='SEDAN'",Integer.class)).isEqualTo(2);
    }
}
