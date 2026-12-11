package com.example.app.service;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

@Service
public class EmailService {

    private final JavaMailSender mailSender;
    private final boolean mailEnabled;
    private final String fromAddress;
    private final String configuredBaseUrl;

    public EmailService(
            JavaMailSender mailSender,
            @Value("${app.mail.enabled}") boolean mailEnabled,
            @Value("${app.mail.from}") String fromAddress,
            @Value("${app.base-url:}") String configuredBaseUrl) {
        this.mailSender = mailSender;
        this.mailEnabled = mailEnabled;
        this.fromAddress = fromAddress;
        this.configuredBaseUrl = configuredBaseUrl;
    }

    public void sendActivationEmail(String to, String activationUrl) {
        String subject = "Activate Your Account";
        String htmlContent = """
            <div style="font-family: Arial, sans-serif; max-width: 500px; padding: 20px; background-color: #181426; color: #fdf4ff; border-radius: 8px;">
                <h2 style="color: #f43f5e;">Welcome!</h2>
                <p>Thank you for registering. Please click the button below to verify your email address:</p>
                <div style="margin: 25px 0;">
                    <a href="%s" style="background-color: #f43f5e; color: #ffffff; padding: 12px 24px; text-decoration: none; border-radius: 6px; font-weight: bold; display: inline-block;">
                        Activate Account
                    </a>
                </div>
                <p style="color: #a79cb8; font-size: 0.85rem;">This link is valid for 24 hours.</p>
            </div>
            """.formatted(activationUrl);

        dispatch(to, subject, htmlContent, activationUrl, "ACCOUNT ACTIVATION");
    }

    public void sendPasswordResetEmail(String to, String resetUrl) {
        String subject = "Reset Your Password";
        String htmlContent = """
            <div style="font-family: Arial, sans-serif; max-width: 500px; padding: 20px; background-color: #181426; color: #fdf4ff; border-radius: 8px;">
                <h2 style="color: #f43f5e;">Password Reset Request</h2>
                <p>We received a request to reset your password. Click the button below to set a new password:</p>
                <div style="margin: 25px 0;">
                    <a href="%s" style="background-color: #f43f5e; color: #ffffff; padding: 12px 24px; text-decoration: none; border-radius: 6px; font-weight: bold; display: inline-block;">
                        Set New Password
                    </a>
                </div>
                <p style="color: #a79cb8; font-size: 0.85rem;">This link expires in 15 minutes. If you did not make this request, you can safely ignore this email.</p>
            </div>
            """.formatted(resetUrl);

        dispatch(to, subject, htmlContent, resetUrl, "PASSWORD RESET");
    }

    private void dispatch(String to, String subject, String htmlBody, String rawLink, String logLabel) {
        if (!mailEnabled) {
            // ==============================================================
            // DEV MODE: Console simulation
            // ==============================================================
            System.out.println("=============================================================");
            System.out.println("[DEV MODE - EMAIL SIMULATION]");
            System.out.println("Event:   " + logLabel);
            System.out.println("To:      " + to);
            System.out.println("Subject: " + subject);
            System.out.println("Link:    " + rawLink);
            System.out.println("=============================================================");
            return;
        }

        // ==============================================================
        // PROD / RELEASE MODE: Real SMTP Delivery
        // ==============================================================
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");

            helper.setFrom(fromAddress);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(htmlBody, true); // true = HTML content

            mailSender.send(message);
            System.out.println("[PROD] Real email dispatched successfully to: " + to + " (" + logLabel + ")");

        } catch (MessagingException e) {
            System.err.println("[EMAIL ERROR] Failed to send email to " + to + ": " + e.getMessage());
        }
    }

    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void printStartupBanner() {
        System.out.println("\n#############################################################");
        if (mailEnabled) {
            System.out.println("  STATUS: [ RELEASE / ONLINE MODE ]");
            System.out.println("  REAL SMTP DISPATCH: ACTIVE");
            System.out.println("  Sender:   " + fromAddress);
            System.out.println("  Base URL: " + (configuredBaseUrl.isBlank() ? "(Dynamic from request)" : configuredBaseUrl));
        } else {
            System.out.println("  STATUS: [ DEV / LOCAL MODE ]");
            System.out.println("  REAL SMTP DISPATCH: DISABLED (Simulating in console)");
        }
        System.out.println("#############################################################\n");
    }

}