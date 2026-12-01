package com.recruiter;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile({"dev", "test"})
class DevMessageSender implements MessageSender {
    private final Db db;

    DevMessageSender(Db db) { this.db = db; }

    @Override
    public void send(String channel, String recipient, String body) {
        db.exec("insert into dev_outbox (channel, recipient, body) values (?,?,?)", channel, recipient, body);
    }
}
