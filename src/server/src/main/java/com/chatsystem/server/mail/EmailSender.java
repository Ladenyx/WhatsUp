package com.chatsystem.server.mail;

/** Outbound plain-text email delivery port configured via {@code chatsystem.smtp.*}. */
public interface EmailSender {
    EmailDeliveryResult sendPlainText(String toEmail, String subject, String body);
}
