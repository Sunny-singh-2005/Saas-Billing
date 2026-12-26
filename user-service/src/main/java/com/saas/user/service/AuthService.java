package com.saas.user.service;

import com.saas.user.dto.request.LoginRequest;
import com.saas.user.dto.response.LoginResponse;
import com.saas.user.entity.User;
import com.saas.user.exception.BadRequestException;
import com.saas.user.repository.UserRepository;
import com.saas.common.security.AuthUser;
import com.saas.common.security.JwtTokens;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokens jwtTokens;

    public LoginResponse login(LoginRequest request) {

        User user = userRepository.findByEmail(request.getEmail().trim().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new BadRequestException("Invalid credentials"));

        if (!passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            throw new BadRequestException("Invalid credentials");
        }

        String token = jwtTokens.create(new AuthUser(
                user.getId(), user.getTenant().getId(), user.getEmail(), user.getRole().name()));

        return new LoginResponse(token);
    }
}