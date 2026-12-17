package com.superagent.notify;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.notify.ChannelInstance;
import com.superagent.core.notify.ChannelType;
import com.superagent.core.notify.Notification;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import javax.mail.Authenticator;
import javax.mail.Message;
import javax.mail.PasswordAuthentication;
import javax.mail.Session;
import javax.mail.Transport;
import javax.mail.internet.InternetAddress;
import javax.mail.internet.MimeMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Mail through the company's own SMTP server. A notification addressed to a person goes to the address on their
 * account; one without a recipient goes to the channel's default recipients (comma-separated). Settings are per
 * channel, so each company keeps its own server and account.
 */
@Component
public class EmailChannel implements NotifyChannel {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, String>> CONFIG = new TypeReference<>() { };

    /** Sends one message; separate so the recipient/format rules can be tested without a server. */
    @FunctionalInterface
    interface Mailer {
        void send(Map<String, String> config, String from, List<String> to, String subject, String text)
                throws Exception;
    }

    private final UserStore users;
    private final Mailer mailer;

    @Autowired
    public EmailChannel(UserStore users) {
        this(users, EmailChannel::sendSmtp);
    }

    EmailChannel(UserStore users, Mailer mailer) {
        this.users = users;
        this.mailer = mailer;
    }

    @Override
    public ChannelType type() {
        return ChannelType.EMAIL;
    }

    @Override
    public void send(ChannelInstance channel, Notification n, String config, String target) throws Exception {
        Map<String, String> cfg = config == null || config.isBlank() ? Map.of() : JSON.readValue(config, CONFIG);
        List<String> to = recipients(n, channel, target);
        if (to.isEmpty()) {
            throw new IllegalArgumentException("邮件渠道没有收件人：给收件人登记邮箱，或在渠道里填默认收件人");
        }
        String from = cfg.getOrDefault("from", cfg.get("username"));
        if (from == null || from.isBlank()) {
            throw new IllegalArgumentException("邮件渠道没有填发件人");
        }
        if (cfg.get("host") == null || cfg.get("host").isBlank()) {
            throw new IllegalArgumentException("邮件渠道没有填 SMTP 地址");
        }
        mailer.send(cfg, from.strip(), to, NotifyTemplate.headline(n), NotifyTemplate.text(n));
    }

    /** The person the delivery is for (a route may name a department's manager), else the notification's, else the channel's. */
    private List<String> recipients(Notification n, ChannelInstance channel, String target) {
        List<String> out = new ArrayList<>();
        for (String person : new String[]{target, n.recipient()}) {
            if (person == null || person.isBlank()) {
                continue;
            }
            users.findById(person).map(User::email).filter(e -> e != null && !e.isBlank()).ifPresent(out::add);
            if (!out.isEmpty()) {
                break;
            }
        }
        if (out.isEmpty() && channel.target() != null) {
            for (String part : channel.target().split(",")) {
                String email = part.strip();
                if (!email.isEmpty()) {
                    out.add(email);
                }
            }
        }
        return out;
    }

    private static void sendSmtp(Map<String, String> cfg, String from, List<String> to, String subject, String text)
            throws Exception {
        boolean ssl = "true".equalsIgnoreCase(cfg.getOrDefault("ssl", "false"));
        boolean starttls = "true".equalsIgnoreCase(cfg.getOrDefault("starttls", "true"));
        String username = cfg.get("username");
        String password = cfg.get("password");

        Properties props = new Properties();
        props.put("mail.smtp.host", cfg.getOrDefault("host", "").strip());
        props.put("mail.smtp.port", String.valueOf(number(cfg.get("port"), ssl ? 465 : 587)));
        props.put("mail.smtp.auth", username != null && !username.isBlank() ? "true" : "false");
        props.put("mail.smtp.starttls.enable", String.valueOf(starttls));
        props.put("mail.smtp.ssl.enable", String.valueOf(ssl));
        props.put("mail.smtp.connectiontimeout", "10000");
        props.put("mail.smtp.timeout", "10000");
        props.put("mail.smtp.writetimeout", "10000");

        Authenticator auth = username == null || username.isBlank() ? null : new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(username, password == null ? "" : password);
            }
        };
        Session session = auth == null ? Session.getInstance(props) : Session.getInstance(props, auth);
        MimeMessage message = new MimeMessage(session);
        message.setFrom(new InternetAddress(from));
        message.setRecipients(Message.RecipientType.TO, InternetAddress.parse(String.join(",", to)));
        message.setSubject(subject, "UTF-8");
        message.setText(text, "UTF-8");
        Transport.send(message);
    }

    private static int number(String raw, int fallback) {
        try {
            return raw == null || raw.isBlank() ? fallback : Integer.parseInt(raw.strip());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
