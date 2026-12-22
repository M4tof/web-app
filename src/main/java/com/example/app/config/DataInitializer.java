package com.example.app.config;

import com.example.app.entity.Role;
import com.example.app.entity.User;
import com.example.app.repository.RoleRepository;
import com.example.app.repository.UserRepository;
import com.example.app.service.PasswordService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.util.Set;

@Component
public class DataInitializer implements CommandLineRunner {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordService passwordService;

    // Configurable via server.env, with built-in fallbacks:
    @Value("${app.default-admin.email}")
    private String adminEmail;

    @Value("${app.default-admin.password}")
    private String adminPassword;

    public DataInitializer(UserRepository userRepository,
                           RoleRepository roleRepository,
                           PasswordService passwordService) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.passwordService = passwordService;
    }

    @Override
    public void run(String... args) {
        // 1. Ensure system roles exist in PostgreSQL
        Role adminRole = roleRepository.findByName("ROLE_ADMIN")
                .orElseGet(() -> roleRepository.save(new Role("ROLE_ADMIN")));
        Role userRole = roleRepository.findByName("ROLE_USER")
                .orElseGet(() -> roleRepository.save(new Role("ROLE_USER")));

        // 2. Check if default admin account already exists
        if (userRepository.findByEmail(adminEmail).isEmpty()) {
            User admin = new User();
            admin.setEmail(adminEmail);
            // Hashes with Argon2id + runtime pepper from server.env
            admin.setPasswordHash(passwordService.hashPassword(adminPassword));
            admin.setActivated(true);
            admin.setBanned(false);
            admin.setRoles(Set.of(adminRole, userRole));

            userRepository.save(admin);

            System.out.println("\n=============================================================");
            System.out.println("  [BOOTSTRAP] DEFAULT ADMIN ACCOUNT INITIALIZED:");
            System.out.println("  Email:    " + adminEmail);
            System.out.println("  Password: " + adminPassword);
            System.out.println("  Role:     ROLE_ADMIN (Activated)");
            System.out.println("=============================================================\n");
        }
    }
}