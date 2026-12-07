package com.chatsystem.server.mail;

import com.chatsystem.server.config.ChatServerProperties;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Component;

/** SMTP mail sender backed by {@link ChatServerProperties.SmtpProperties}. */
@Component
public class SmtpEmailSender implements EmailSender {
    private static final Logger LOG = LoggerFactory.getLogger(SmtpEmailSender.class);
    private static final int SMTP_TIMEOUT_MS = 5000;

    private final ChatServerProperties properties;

    public SmtpEmailSender(ChatServerProperties properties) {
        this.properties = Objects.requireNonNull(properties, "properties");
    }

    @Override
    public EmailDeliveryResult sendPlainText(String toEmail, String subject, String body) {
        Objects.requireNonNull(toEmail, "toEmail");
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(body, "body");

        ChatServerProperties.SmtpProperties smtp = properties.smtp();
        if (smtp.username().isBlank() || smtp.password().isBlank()) {
            return EmailDeliveryResult.failed("Chưa cấu hình tài khoản SMTP trên máy chủ.");
        }

        try {
            JavaMailSenderImpl sender = buildMailSender(smtp);
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(smtp.username());
            message.setTo(toEmail);
            message.setSubject(subject);
            message.setText(body);
            sender.send(message);
            return EmailDeliveryResult.ok();
        } catch (MailException ex) {
            LOG.warn("SMTP delivery failed to {}: {}", toEmail, ex.getMessage());
            return EmailDeliveryResult.failed("Gửi email thất bại: " + ex.getMessage());
        }
    }

    private static JavaMailSenderImpl buildMailSender(ChatServerProperties.SmtpProperties smtp) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(smtp.host());
        sender.setPort(smtp.port());
        sender.setUsername(smtp.username());
        sender.setPassword(smtp.password());
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());

        Properties javaMail = sender.getJavaMailProperties();
        javaMail.put("mail.smtp.auth", "true");
        if (smtp.port() == 465) {
            javaMail.put("mail.smtp.ssl.enable", "true");
        } else {
            javaMail.put("mail.smtp.starttls.enable", "true");
        }
        String timeout = Integer.toString(SMTP_TIMEOUT_MS);
        javaMail.put("mail.smtp.connectiontimeout", timeout);
        javaMail.put("mail.smtp.timeout", timeout);
        javaMail.put("mail.smtp.writetimeout", timeout);
        return sender;
    }
}
