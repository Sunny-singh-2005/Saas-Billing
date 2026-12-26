package com.saas.user.service;

import com.saas.user.dto.request.SignupRequest;
import com.saas.user.entity.*;
import com.saas.user.exception.BadRequestException;
import com.saas.user.exception.ResourceNotFoundException;
import com.saas.user.repository.TenantRepository;
import com.saas.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class UserService {
    private final UserRepository userRepository;
    private final TenantRepository tenantRepository;
    private final PasswordEncoder passwordEncoder;

    /** Creates a tenant and its first admin in one transaction. */
    @Transactional
    public User signup(SignupRequest request) {
        if (tenantRepository.findByDomain(request.getDomain()).isPresent()
                || tenantRepository.findByName(request.getCompanyName()).isPresent()) {
            throw new BadRequestException("Company name or domain already registered");
        }
        Tenant tenant = tenantRepository.save(Tenant.builder()
                .name(request.getCompanyName())
                .domain(request.getDomain())
                .status(TenantStatus.ACTIVE)
                .build());
        return save(tenant, request.getEmail(), request.getPassword(), UserRole.ADMIN);
    }

    @Transactional
    public User addUser(UUID tenantId, String email, String password, UserRole role) {
        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Tenant not found"));
        return save(tenant, email, password, role);
    }

    private User save(Tenant tenant, String rawEmail, String password, UserRole role) {
        String email = rawEmail.trim().toLowerCase(Locale.ROOT);
        if (userRepository.findByEmail(email).isPresent()) {
            throw new BadRequestException("Email already exists");
        }
        return userRepository.save(User.builder()
                .tenant(tenant)
                .email(email)
                .password(passwordEncoder.encode(password))
                .role(role)
                .status(UserStatus.ACTIVE)
                .build());
    }
}
