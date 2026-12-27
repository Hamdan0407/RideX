package com.ridex.gateway.engagement;

import java.util.UUID;

public interface NotificationSender {
    void send(String token,String type,UUID notificationId)throws Exception;
}
