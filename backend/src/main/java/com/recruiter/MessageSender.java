package com.recruiter;

/**
 * Delivers email and SMS. Only a development implementation exists. Without the dev or test
 * profile the application refuses to start, so nobody can run it believing messages are sent.
 */
interface MessageSender {
    void send(String channel, String recipient, String body);
}
