package com.saas.user.controller;

import com.saas.common.security.AuthUser;
import com.saas.user.api.ApiResponse;
import com.saas.user.dto.request.CreateUserRequest;
import com.saas.user.dto.request.SignupRequest;
import com.saas.user.dto.response.UserResponse;
import com.saas.user.entity.User;
import com.saas.user.entity.UserRole;
import com.saas.user.mapper.UserMapper;
import com.saas.user.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class UserController {
    private final UserService userService;

    @PostMapping("/api/signup")
    public ApiResponse<UserResponse> signup(@Valid @RequestBody SignupRequest request) {
        return ok("Signup successful", userService.signup(request));
    }

    /** The tenant always comes from the caller's token, never from the request. */
    @PostMapping("/api/users")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<UserResponse> addUser(@AuthenticationPrincipal AuthUser caller,
                                             @Valid @RequestBody CreateUserRequest request) {
        return ok("User created", userService.addUser(caller.tenantId(), request.getEmail(),
                request.getPassword(), UserRole.valueOf(request.getRole())));
    }

    private ApiResponse<UserResponse> ok(String message, User user) {
        return ApiResponse.<UserResponse>builder()
                .success(true)
                .message(message)
                .data(UserMapper.toResponse(user))
                .build();
    }
}
