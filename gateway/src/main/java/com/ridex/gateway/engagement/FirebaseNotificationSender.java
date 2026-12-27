package com.ridex.gateway.engagement;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.Message;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class FirebaseNotificationSender implements NotificationSender {
    @Override public void send(String token,String type,UUID notificationId)throws Exception{
        FirebaseApp app;
        synchronized(FirebaseNotificationSender.class){
            if(FirebaseApp.getApps().isEmpty())app=FirebaseApp.initializeApp(FirebaseOptions.builder().setCredentials(GoogleCredentials.getApplicationDefault()).build());
            else app=FirebaseApp.getInstance();
        }
        Message message=Message.builder().setToken(token).putData("type",type).putData("notificationId",notificationId.toString()).build();
        FirebaseMessaging.getInstance(app).send(message);
    }
}
